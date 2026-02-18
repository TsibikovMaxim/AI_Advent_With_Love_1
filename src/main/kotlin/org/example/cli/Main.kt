package org.example.cli

import kotlinx.coroutines.runBlocking
import org.example.api.CompletionOptions
import org.example.api.ProxyApiClient
import org.example.config.loadConfigOrThrow
import org.example.model.ChatMessage

fun main(args: Array<String>): Unit = runBlocking {
    runCatching {
        val config = loadConfigOrThrow()
        val client = ProxyApiClient(config)
        val prompt = resolvePrompt(args)

        println("=== Day 2: Response Control Demo ===")
        println("model: ${config.model}")
        println("request: $prompt")
        println()

        val baseAnswer = client.complete(
            messages = listOf(ChatMessage(role = "user", content = prompt)),
        )

        val controlledAnswer = client.complete(
            messages = listOf(ChatMessage(role = "user", content = prompt)),
            options = CompletionOptions(
                systemInstruction = """
                    Отвечай строго в формате:
                    1) Короткий ответ: <1 предложение>
                    2) Пример: <1 предложение>
                    3) Итог: <1 предложение>
                    Ограничение: до 60 слов.
                    В конце поставь маркер [END].
                """.trimIndent(),
                maxTokens = 120,
                stop = listOf("[END]"),
            ),
        )

        println("----- Без ограничений -----")
        println(baseAnswer)
        println("chars: ${baseAnswer.length}")
        println()

        println("----- С ограничениями -----")
        println(controlledAnswer)
        println("chars: ${controlledAnswer.length}")
    }.onFailure { error ->
        System.err.println(error.message ?: "Unknown error")
    }
}

private fun resolvePrompt(args: Array<String>): String {
    if (args.isNotEmpty()) return args.joinToString(" ")

    val envPrompt = System.getenv("PROMPT")
    if (!envPrompt.isNullOrBlank()) return envPrompt

    return "Объясни, как научиться писать качественные промпты для LLM."
}
