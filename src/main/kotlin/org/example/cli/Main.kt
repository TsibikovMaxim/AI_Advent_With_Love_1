package org.example.cli

import org.example.api.ProxyApiClient
import org.example.config.loadConfigOrThrow
import org.example.model.ChatMessage
import kotlin.math.min

fun main(args: Array<String>) {
    runCatching {
        val config = loadConfigOrThrow()
        val client = ProxyApiClient(config)
        val request = resolveRequest(args)
        val expectedAnswer = System.getenv("EXPECTED_ANSWER")?.takeIf { it.isNotBlank() }

        val temperatures = listOf(0.0, 0.7, 1.2)
        val results = mutableListOf<TempResult>()

        printHeader(config.model, request, expectedAnswer)

        temperatures.forEach { temperature ->
            val result = runTemperatureCase(client, request, temperature)
            results += result
            printCaseResult(result)
        }

        printJudgeOpinion(client, request, expectedAnswer, results)
    }.onFailure { error ->
        System.err.println("Fatal error: ${formatThrowable(error)}")
    }
}

private data class TempResult(
    val temperature: Double,
    val answer: String?,
    val error: String?,
)

private fun runTemperatureCase(
    client: ProxyApiClient,
    request: String,
    temperature: Double,
): TempResult {
    val result = runCatching {
        client.complete(
            messages = listOf(ChatMessage(role = "user", content = request)),
            temperature = temperature,
        )
    }
    return if (result.isSuccess) {
        TempResult(temperature = temperature, answer = result.getOrNull(), error = null)
    } else {
        TempResult(temperature = temperature, answer = null, error = formatThrowable(result.exceptionOrNull()))
    }
}

private fun printCaseResult(result: TempResult) {
    println("\n${line()}")
    println("Temperature = ${result.temperature}")
    println(line())
    println("Answer:")
    val text = result.answer ?: "<failed> ${result.error ?: "unknown error"}"
    println(formatBlock(text))
}

private fun printJudgeOpinion(
    client: ProxyApiClient,
    request: String,
    expectedAnswer: String?,
    results: List<TempResult>,
) {
    val successful = results.filter { it.answer != null }
    println("\n${line()}")
    println("Judge Opinion")
    println(line())
    if (successful.isEmpty()) {
        println("No successful answers to compare.")
        return
    }

    val judgePrompt = buildString {
        appendLine("Ты оцениваешь ответы одной и той же задачи при разных temperature.")
        appendLine("Задача: $request")
        if (expectedAnswer != null) appendLine("Ожидаемый точный ответ: $expectedAnswer")
        appendLine()
        appendLine("Оцени по критериям:")
        appendLine("1) точность")
        appendLine("2) креативность")
        appendLine("3) разнообразие")
        appendLine()
        appendLine("Затем сделай вывод: для каких задач лучше подходят temperature=0, 0.7, 1.2.")
        appendLine("Формат ответа:")
        appendLine("- Краткое сравнение")
        appendLine("- Рекомендации по применению каждой температуры")
        appendLine()
        results.forEach { r ->
            appendLine("temperature=${r.temperature}")
            appendLine(r.answer ?: "<failed> ${r.error}")
            appendLine()
        }
    }

    val verdict = runCatching {
        client.complete(
            messages = listOf(ChatMessage(role = "user", content = judgePrompt)),
            temperature = 0.2,
        )
    }

    if (verdict.isSuccess) {
        println(formatBlock(verdict.getOrNull().orEmpty()))
    } else {
        println("Judge failed: ${formatThrowable(verdict.exceptionOrNull())}")
    }
}

private fun resolveRequest(args: Array<String>): String {
    if (args.isNotEmpty()) return args.joinToString(" ")
    val envPrompt = System.getenv("TASK")?.takeIf { it.isNotBlank() }
    if (envPrompt != null) return envPrompt
    return "Придумай короткий план, как за 30 дней улучшить навык программирования."
}

private fun printHeader(model: String, request: String, expectedAnswer: String?) {
    println(line())
    println("Day 4: Temperature Comparison")
    println(line())
    println("model: $model")
    println("request: $request")
    if (expectedAnswer != null) println("expected answer: $expectedAnswer")
}

private fun formatThrowable(t: Throwable?): String {
    if (t == null) return "unknown error"
    val type = t::class.simpleName ?: t::class.java.name
    val msg = t.message?.trim().orEmpty()
    if (msg.isNotEmpty()) return "$type: $msg"
    val cause = t.cause
    if (cause != null) {
        val cType = cause::class.simpleName ?: cause::class.java.name
        val cMsg = cause.message?.trim().orEmpty()
        return if (cMsg.isNotEmpty()) "$type -> $cType: $cMsg" else "$type -> $cType"
    }
    return type
}

private fun formatBlock(text: String, width: Int = 100): String {
    val lines = text.lines()
    return lines.joinToString("\n") { raw ->
        if (raw.isBlank()) "|"
        else wrapLine(raw, width).joinToString("\n") { part -> "| $part" }
    }
}

private fun wrapLine(text: String, width: Int): List<String> {
    if (text.length <= width) return listOf(text)
    val parts = mutableListOf<String>()
    var cursor = 0
    while (cursor < text.length) {
        val end = min(cursor + width, text.length)
        if (end == text.length) {
            parts += text.substring(cursor, end)
            break
        }
        val split = text.lastIndexOf(' ', end).takeIf { it > cursor } ?: end
        parts += text.substring(cursor, split).trim()
        cursor = split + 1
    }
    return parts
}

private fun line(length: Int = 72): String = "=".repeat(length)
