package com.example.os_demo

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class OsDemoApplication

fun main(args: Array<String>) {
	runApplication<OsDemoApplication>(*args)
}
