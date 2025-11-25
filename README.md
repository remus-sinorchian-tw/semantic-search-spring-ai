# OpenSearch Hybrid Search Demo

## Initial idea

Imagine a user asks: "What movies by the director of Titanic came out in the 90s?". The steps to be done for an intelligent research assistant are:

- Step 1: Query Enhancement (with the Knowledge Graph)

  Before you even touch OpenSearch, the user's query is first analyzed by an NLP layer that consults the Knowledge Graph.

  Entity Linking: The system identifies "Titanic" as an entity (a movie).

  Graph Traversal: It queries the KG to find "Titanic" $\rightarrow$ directed_by $\rightarrow$ "James Cameron".

  Enrichment: The system now knows the user is asking about "James Cameron". It enriches the query with this new, highly specific, factual data.
  The simple query is transformed into a much richer "intent":
  Keywords: "James Cameron", "movie", "90s", "Titanic"
  Semantic Meaning: "films from the 1990s directed by James Cameron"

- Step 2: Hybrid Retrieval (with OpenSearch)

  This enriched query is now sent to OpenSearch, which performs a hybrid search.

  Vector Search (k-NN): The vector for "films from the 1990s directed by James Cameron" is used to find documents that are semantically similar.3 This might find an article titled "The Vision of James Cameron" or a review of Terminator 2 that discusses his 90s-era work, even if it doesn't use the exact keywords.

  Keyword Search (BM25): The high-value keywords "James Cameron", "Titanic", "True Lies", "Terminator 2" (which the KG might also know are his 90s movies) are used to find documents with those exact terms. This ensures precision.

  OpenSearch's hybrid search then uses a fusion technique (like Reciprocal Rank Fusion, or RRF) to combine both sets of results, producing a single, highly relevant list of candidate documents.

- Step 3: Synthesis & Verification (with KG + LLM)

  This is where the magic happens. You don't just show the user a list of blue links.

  Context Building: The top documents retrieved from OpenSearch are fed to a Large Language Model (LLM) as "context."

  Fact-Checking: The LLM can use the Knowledge Graph again to verify facts found in the retrieved text. If one article says Titanic won 10 Oscars and another says 11, the KG (which has this as a structured fact) can confirm the correct number is 11.

  Answer Generation: The LLM synthesizes a direct, natural-language answer based only on the retrieved context and the verified facts.

  The final answer isn't a search result; it's a direct response: "James Cameron directed Terminator 2: Judgment Day (1991), True Lies (1994), and Titanic (1997) in the 1990s."

## Project Overview

This demo goal is to respond to questions about a specific set of books.
The books have the embeddings calculated with the help of an ML model and these are then pushed into OpenSearch.
Neo4j is used as a Knowledge Graph to store relational information about these books.
The assistant uses the LLM to extract information from the user's query, the OpenSearch Hybrid Search results and the Knowledge Graph results to eventually respond to questions about the books.

## Steps to setup and run the project

1. `./gradlew bootRun`