package com.example.os_demo
import org.opensearch.client.opensearch.OpenSearchClient
import org.opensearch.client.opensearch.indices.DeleteIndexRequest
import org.opensearch.client.opensearch.indices.ExistsRequest
import org.slf4j.LoggerFactory
import org.springframework.ai.document.Document
import org.springframework.ai.reader.tika.TikaDocumentReader
import org.springframework.ai.transformer.splitter.TokenTextSplitter
import org.springframework.ai.vectorstore.VectorStore
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.data.neo4j.core.Neo4jClient
import org.springframework.stereotype.Service
import java.io.File

@Service
class IngestService(
    private val vectorStore: VectorStore,
    private val neo4jClient: Neo4jClient,
    private val openSearchClient: OpenSearchClient,
    @Value("\${app.docs-path}") private val docsPath: String
) {

    private val logger = LoggerFactory.getLogger(IngestService::class.java)

    // Match your Python KG_FACTS
    val kgFacts = listOf(
        "CREATE (b:Book {title: 'A tale of two cities'})",
        "CREATE (a:Author {name: 'Charles Dickens'})",
        "CREATE (g1:Genre {name: 'Historical Novel'})",
        "CREATE (c1:Concept {name: 'Drama'})",
        "CREATE (c2:Concept {name: 'Resurrection'})",
        "CREATE (c3:Concept {name: 'Sacrifice'})",
        "CREATE (c4:Concept {name: 'French Revolution'})",

        "CREATE (b:Book {title: 'The great Gatsby'})",
        "CREATE (a:Author {name: 'F Scott Fitzgerald'})",
        "CREATE (g1:Genre {name: 'Novel'})",
        "CREATE (c1:Concept {name: 'Literary fiction'})",
        "CREATE (c2:Concept {name: 'New York City'})",
        "CREATE (c3:Concept {name: 'Long Island'})",
        "CREATE (c4:Concept {name: 'Wealth'})",
        "CREATE (c5:Concept {name: 'Corruption'})",

        "CREATE (b:Book {title: 'Adventures of Huckleberry Finn'})",
        "CREATE (a:Author {name: 'Mark Twain'})",
        "CREATE (g1:Genre {name: 'Novel'})",
        "CREATE (c1:Concept {name: 'Literary fiction'})",
        "CREATE (c2:Concept {name: 'Adventure'})",
        "CREATE (c3:Concept {name: 'Mississippi River'})",
        "CREATE (c4:Concept {name: 'Morality'})",
        "CREATE (c5:Concept {name: 'Slavery'})",

        // Relationships
        "MATCH (b:Book {title: 'A tale of two cities'}), (a:Author {name: 'Charles Dickens'}) CREATE (b)-[:WRITTEN_BY]->(a)",
        "MATCH (b:Book {title: 'A tale of two cities'}), (g:Genre {name: 'Historical Novel'}) CREATE (b)-[:HAS_GENRE]->(g)",
        "MATCH (b:Book {title: 'A tale of two cities'}), (c:Concept {name: 'Drama'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'A tale of two cities'}), (c:Concept {name: 'Resurrection'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'A tale of two cities'}), (c:Concept {name: 'Sacrifice'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'A tale of two cities'}), (c:Concept {name: 'French Revolution'}) CREATE (b)-[:DISCUSSES]->(c)",

        "MATCH (b:Book {title: 'The great Gatsby'}), (a:Author {name: 'F Scott Fitzgerald'}) CREATE (b)-[:WRITTEN_BY]->(a)",
        "MATCH (b:Book {title: 'The great Gatsby'}), (g:Genre {name: 'Novel'}) CREATE (b)-[:HAS_GENRE]->(g)",
        "MATCH (b:Book {title: 'The great Gatsby'}), (c:Concept {name: 'Literary fiction'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'The great Gatsby'}), (c:Concept {name: 'New York City'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'The great Gatsby'}), (c:Concept {name: 'Long Island'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'The great Gatsby'}), (c:Concept {name: 'Wealth'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'The great Gatsby'}), (c:Concept {name: 'Corruption'}) CREATE (b)-[:DISCUSSES]->(c)",

        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (a:Author {name: 'Mark Twain'}) CREATE (b)-[:WRITTEN_BY]->(a)",
        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (g:Genre {name: 'Novel'}) CREATE (b)-[:HAS_GENRE]->(g)",
        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (c:Concept {name: 'Literary fiction'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (c:Concept {name: 'Adventure'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (c:Concept {name: 'Mississippi River'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (c:Concept {name: 'Morality'}) CREATE (b)-[:DISCUSSES]->(c)",
        "MATCH (b:Book {title: 'Adventures of Huckleberry Finn'}), (c:Concept {name: 'Slavery'}) CREATE (b)-[:DISCUSSES]->(c)"
    )

    fun ingest() {
        populateKg()
        val chunks = loadAndChunkDocuments()
        if (chunks.isNotEmpty()) {
            populateOpenSearch(chunks)
        } else {
            logger.warn("No documents found in $docsPath")
        }
    }

    private fun populateKg() {
        logger.info("Populating Knowledge Graph...")
        // 1. Clear old data
        neo4jClient.query("MATCH (n) DETACH DELETE n").run()

        // 2. Insert facts
        kgFacts.forEach { fact ->
            neo4jClient.query(fact).run()
        }
        logger.info("Knowledge Graph populated.")
    }

    private fun loadAndChunkDocuments(): List<Document> {
        val folder = File(docsPath)
        if (!folder.exists()) return emptyList()

        logger.info("📖 Processing documents in '$docsPath'...")
        val resolver = PathMatchingResourcePatternResolver()
        val resources = resolver.getResources("file:$docsPath/*.*")

        // FIX: Reduced chunk size to 200 tokens to fit 'all-minilm' context window (approx 256 tokens)
        val splitter = TokenTextSplitter(200, 100, 5, 50, true)

        val allChunks = mutableListOf<Document>()

        resources.forEach { resource ->
            try {
                logger.info("Reading ${resource.filename}...")
                val reader = TikaDocumentReader(resource)
                val docs = reader.get() // Tika reads the whole file

                // Split
                val chunks = splitter.apply(docs)

                // Add metadata (source_book)
                chunks.forEachIndexed { index, chunk ->
                    chunk.metadata["source_book"] = resource.filename
                    chunk.metadata["chunk_id"] = "${resource.filename}-p$index"
                }

                logger.info("✅ Loaded ${resource.filename}: Split into ${chunks.size} chunks.")
                allChunks.addAll(chunks)

            } catch (e: Exception) {
                logger.error("❌ Error processing ${resource.filename}", e)
            }
        }
        return allChunks
    }

    private fun populateOpenSearch(chunks: List<Document>) {
        val indexName = "book_chunks"
        logger.info("Populating OpenSearch index '$indexName'...")

        // 1. Delete Index if exists (Using raw client)
        val exists = openSearchClient.indices().exists(ExistsRequest.Builder().index(indexName).build()).value()
        if (exists) {
            openSearchClient.indices().delete(DeleteIndexRequest.Builder().index(indexName).build())
            logger.info("Deleted existing index.")
        }

        // 2. Ingest (Spring AI VectorStore handles embedding and indexing automatically)
        logger.info("⚡ Ingesting ${chunks.size} chunks...")

        // We ingest in batches
        val batchSize = 3
        chunks.chunked(batchSize).forEach { batch ->
            try {
                vectorStore.add(batch)
                print(".")
            } catch (e: Exception) {
                logger.error("Error batching", e)
            }
        }

        logger.info("\n🎉 OpenSearch populated.")
    }
}