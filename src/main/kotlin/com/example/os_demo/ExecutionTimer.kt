package com.example.os_demo

import org.slf4j.LoggerFactory
import kotlin.system.measureTimeMillis

object ExecutionTimer {
    @PublishedApi
    internal val logger = LoggerFactory.getLogger(ExecutionTimer::class.java)

    /**
     * Replicates Python's "with ExecutionTimer(...):"
     * Usage: time("Label") { block }
     */
    inline fun <T> time(name: String, block: () -> T): T {
        var result: T
        val timeTaken = measureTimeMillis {
            result = block()
        }
        logger.info("   [Timing] ⏱️  $name: ${timeTaken / 1000.0}s")
        return result
    }

    /**
     * Async version for Coroutines
     */
    suspend inline fun <T> timeSuspend(name: String, crossinline block: suspend () -> T): T {
        val start = System.currentTimeMillis()
        val result = block()
        val duration = System.currentTimeMillis() - start
        logger.info("   [Timing] ⏱️  $name: ${duration / 1000.0}s")
        return result
    }
}