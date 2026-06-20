package com.capo.agent.llm

import org.springframework.core.io.ClassPathResource
import java.nio.charset.StandardCharsets

/**
 * Loads prompt templates from `src/main/resources/prompts/` and fills `{placeholder}` tokens.
 * Prompts live in resource files, never hardcoded in Kotlin. Unknown/absent
 * values render as "n/a" so a sparse testnet snapshot still produces a coherent prompt.
 */
class PromptLoader {
    fun load(resourcePath: String, vars: Map<String, Any?> = emptyMap()): String {
        val raw = ClassPathResource(resourcePath).inputStream.use {
            it.readBytes().toString(StandardCharsets.UTF_8)
        }
        var text = raw
        for ((key, value) in vars) {
            text = text.replace("{$key}", value?.toString() ?: "n/a")
        }
        return text
    }
}
