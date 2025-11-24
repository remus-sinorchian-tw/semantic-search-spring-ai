package com.example.os_demo

import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.json.Json
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.opensearch.client.opensearch.OpenSearchClient
import org.opensearch.client.opensearch._types.FieldValue
import org.opensearch.client.opensearch.core.SearchRequest
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.prompt.PromptTemplate
import org.springframework.ai.converter.BeanOutputConverter
import org.springframework.ai.embedding.EmbeddingModel
import org.springframework.data.neo4j.core.Neo4jClient
import org.springframework.stereotype.Service
import java.io.StringReader

// Data Class for Analysis Output
data class QueryAnalysis(
    val semantic_query: String,
    val keywords: List<String>,
    val kg_entities: List<String>
)

@Service
class SearchService(
    chatClientBuilder: ChatClient.Builder,
    private val embeddingModel: EmbeddingModel,
    private val neo4jClient: Neo4jClient,
    private val openSearchClient: OpenSearchClient,
    private val objectMapper: ObjectMapper
) {
    private val logger = LoggerFactory.getLogger(SearchService::class.java)
    private val chatClient = chatClientBuilder.build()

    /**
     * Runs the full RAG pipeline and returns the synthesized answer string.
     */
    suspend fun runAssistant(userQuery: String): String {
        println("\n🚀 Processing: '$userQuery'")

        return ExecutionTimer.timeSuspend("Total Pipeline") {
            // 1. Analyze
            println("1️⃣  Analyzing query...")
            val analysis = ExecutionTimer.timeSuspend("Query Analysis") { analyzeQuery(userQuery) }
            println("   Analysis: $analysis")

            // 2. Retrieve (Parallel)
            println("2️⃣  Retrieving context (Parallel execution)...")
            val contextData = ExecutionTimer.timeSuspend("Total Parallel Retrieval") {
                coroutineScope {
                    val kgJob = async { retrieveKgData(analysis.kg_entities) }
                    val osJob = async { retrieveOsData(analysis.semantic_query, analysis.keywords) }

                    mapOf(
                        "question" to userQuery,
                        "kg_context" to kgJob.await(),
                        "os_context" to osJob.await()
                    )
                }
            }

            // 3. Synthesize
            println("3️⃣  Synthesizing answer...")
            println("-".repeat(40))
            val finalAnswer = ExecutionTimer.timeSuspend("Answer Synthesis") {
                synthesizeAnswer(contextData)
            }
            println(finalAnswer) // Log to console as well
            println("\n" + "-".repeat(40))

            finalAnswer // Return the string
        }
    }

    private fun analyzeQuery(query: String): QueryAnalysis {
        val converter = BeanOutputConverter(QueryAnalysis::class.java)
        val prompt = """
            You are a query analysis expert. Analyze the user's query and extract:
            1. 'semantic_query': Core meaning for vector search.
            2. 'keywords': List of specific terms/names.
            3. 'kg_entities': List of entities to look up in a Knowledge Graph.
            
            User Query: {question}
            
            {format}
        """.trimIndent()

        val response = chatClient.prompt()
            .user { u -> u.text(prompt).param("question", query).param("format", converter.format) }
            .call()
            .content()

        return converter.convert(response ?: "No answer found.")
    }

    private fun retrieveKgData(entities: List<String>): String {
        if (entities.isEmpty()) return "No KG entities identified."
        println("   [Parallel] 🕸️  Querying Knowledge Graph for: $entities")

        val entityListStr = objectMapper.writeValueAsString(entities)

        val cypher = """
            MATCH (e) WHERE e.name IN $entityListStr OR e.title IN $entityListStr
            OPTIONAL MATCH path = (e)-[]-(related)
            RETURN e, path
            LIMIT 10
        """.trimIndent()

        return try {
            val results = neo4jClient.query(cypher).fetch().all()
            if (results.isEmpty()) return "No facts found."

            val findings = results.map { record ->
                val path = record["path"]
                if (path != null) {
                    "Fact: $record"
                } else {
                    "Entity: ${record["e"]}"
                }
            }
            findings.joinToString("\n")
        } catch (e: Exception) {
            "KG Error: ${e.message}"
        }
    }

    private fun retrieveOsData(semanticQuery: String, keywords: List<String>): String {
        println("   [Parallel] 🔍 Running OpenSearch Hybrid (Vector + Keyword)...")

        return try {
            // 1. Embed Query
            val vector = embeddingModel.embed(semanticQuery)
            // FIX: Convert List<Double> to FloatArray for OpenSearch Client
            val vectorArray = vector.map { it.toFloat() }.toFloatArray()

            // 2. Construct Query using Type-Safe Builder (DSL)
            val keywordString = keywords.joinToString(" ")

            val request = SearchRequest.Builder()
                .index("book_chunks")
                .size(3)
                .query { q ->
                    q.bool { b ->
                        b.should { s ->
                            s.match { m ->
                                m.field("content")
                                    .query(FieldValue.of(keywordString))
                                    .boost(1.0f)
                            }
                        }
                        b.should { s ->
                            s.knn { k ->
                                k.field("content_vector")
                                    .vector(vectorArray)
                                    .k(3)
                                    .boost(1.0f)
                            }
                        }
                    }
                }
                .build()

            // 3. Execute Search
            val response = openSearchClient.search(request, Any::class.java)

            // 4. Parse Results
            val docs = response.hits().hits().map { hit ->
                val sourceMap = objectMapper.convertValue(hit.source(), Map::class.java)
                val sourceBook = sourceMap["source_book"]
                val content = sourceMap["content"]
                val score = String.format("%.4f", hit.score())

                "Source: $sourceBook (Score: $score)\nContent: $content\n---"
            }

            if (docs.isEmpty()) "No documents found." else docs.joinToString("\n")

        } catch (e: Exception) {
            "OpenSearch Error: ${e.message}"
        }
    }

    private fun synthesizeAnswer(context: Map<String, Any>): String {
        val template = """
            You are a Personal Research Assistant.
            Answer the user's query based ONLY on the provided context.
            
            User Query: {question}
        
            --- Knowledge Graph Context ---
            {kg_context}
        
            --- Book Passages Context ---
            {os_context}
            
            Final Answer:
        """.trimIndent()

        val promptTemplate = PromptTemplate(template)
        val prompt = promptTemplate.create(context)

        // Changed from stream() to call() to return the full string for the Controller
        return chatClient.prompt(prompt).call().content() ?: "No answer generated."
    }
}