package com.capo

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class CapoApplication

fun main(args: Array<String>) {
	runApplication<CapoApplication>(*args)
}
