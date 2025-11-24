package com.example.os_demo

import kotlinx.coroutines.runBlocking
import org.springframework.web.bind.annotation.*

data class SearchRequestDto(val query: String)
data class SearchResponseDto(val answer: String)

@RestController
@RequestMapping("/api")
class GraphRagController(
    private val ingestService: IngestService,
    private val searchService: SearchService
) {

    @PostMapping("/ingest")
    fun runIngest(): String {
        ingestService.ingest()
        return "Ingestion completed successfully."
    }

    @PostMapping("/search")
    fun search(@RequestBody request: SearchRequestDto): SearchResponseDto = runBlocking {
        val answer = searchService.runAssistant(request.query)
        SearchResponseDto(answer)
    }
}