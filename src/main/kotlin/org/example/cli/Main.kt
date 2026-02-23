package org.example.cli

import java.util.concurrent.atomic.AtomicBoolean
import org.example.api.CompletionResult
import org.example.api.ProxyApiClient
import org.example.config.loadConfigOrThrow
import org.example.model.ChatMessage
import kotlin.math.min
import kotlin.system.measureNanoTime

private data class ModelBench(
    val label: String,
    val model: String,
    val docUrl: String,
    val inputPer1M: Double?,
    val outputPer1M: Double?,
)

private data class RunResult(
    val bench: ModelBench,
    val elapsedMs: Long?,
    val content: String?,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
    val estimatedCostUsd: Double?,
    val error: String?,
)

fun main(args: Array<String>) {
    runCatching {
        val config = loadConfigOrThrow()
        val client = ProxyApiClient(config)
        val request = resolveRequest(args)

        val models = listOf(
            ModelBench(
                label = "Weak",
                model = "gpt-4o-mini",
                docUrl = "https://platform.openai.com/docs/models/gpt-4o-mini",
                inputPer1M = 0.15,
                outputPer1M = 0.60,
            ),
            ModelBench(
                label = "Medium",
                model = "gpt-4.1-mini",
                docUrl = "https://platform.openai.com/docs/models/gpt-4.1-mini",
                inputPer1M = 0.40,
                outputPer1M = 1.60,
            ),
            ModelBench(
                label = "Strong",
                model = "gpt-4.1",
                docUrl = "https://platform.openai.com/docs/models/gpt-4.1",
                inputPer1M = 2.00,
                outputPer1M = 8.00,
            ),
        )

        printHeader(request)
        val results = models.map { runOnce(client, it, request) }
        printResults(results)
        printJudgeConclusion(client, request, results)
        printLinks(results)
    }.onFailure { error ->
        System.err.println("Fatal error: ${formatThrowable(error)}")
    }
}

private fun runOnce(client: ProxyApiClient, bench: ModelBench, request: String): RunResult {
    println("\n${line()}")
    println("${bench.label} model: ${bench.model}")
    println(line())

    var response: CompletionResult? = null
    val elapsedNs = runCatching {
        measureNanoTime {
            response = withSpinner("Loading ${bench.model}") {
                client.complete(
                    messages = listOf(ChatMessage(role = "user", content = request)),
                    model = bench.model,
                    temperature = 0.7,
                )
            }
        }
    }

    if (elapsedNs.isFailure) {
        val err = formatThrowable(elapsedNs.exceptionOrNull())
        println("Answer:")
        println(formatBlock("<failed> $err"))
        return RunResult(
            bench = bench,
            elapsedMs = null,
            content = null,
            promptTokens = null,
            completionTokens = null,
            totalTokens = null,
            estimatedCostUsd = null,
            error = err,
        )
    }

    val res = response ?: error("No response body received.")
    val elapsedMs = elapsedNs.getOrThrow() / 1_000_000
    val cost = estimateCostUsd(bench, res.promptTokens, res.completionTokens)

    println("Answer:")
    println(formatBlock(res.content))
    println("Metrics:")
    println("  time: ${elapsedMs} ms")
    println("  tokens: prompt=${res.promptTokens ?: "n/a"}, completion=${res.completionTokens ?: "n/a"}, total=${res.totalTokens ?: "n/a"}")
    println("  estimated cost: ${formatMoney(cost)}")

    return RunResult(
        bench = bench,
        elapsedMs = elapsedMs,
        content = res.content,
        promptTokens = res.promptTokens,
        completionTokens = res.completionTokens,
        totalTokens = res.totalTokens,
        estimatedCostUsd = cost,
        error = null,
    )
}

private fun printHeader(request: String) {
    println(line())
    println("Day 5: Model Versions Benchmark")
    println(line())
    println("Request:")
    println(formatBlock(request))
    println("\nTemperature fixed at 0.7 for fair comparison.")
}

private fun printResults(results: List<RunResult>) {
    println("\n${line()}")
    println("Summary Table")
    println(line())
    println("Model                          Time(ms)  TotalTokens  Est.Cost(USD)  Status")
    println("-------------------------------------------------------------------------")
    results.forEach { r ->
        val name = r.bench.model.padEnd(30).take(30)
        val time = (r.elapsedMs?.toString() ?: "n/a").padEnd(8)
        val tokens = (r.totalTokens?.toString() ?: "n/a").padEnd(11)
        val cost = formatMoney(r.estimatedCostUsd).padEnd(13)
        val status = if (r.error == null) "OK" else "FAILED"
        println("$name  $time  $tokens  $cost  $status")
    }
}

private fun printJudgeConclusion(client: ProxyApiClient, request: String, results: List<RunResult>) {
    val available = results.filter { it.content != null }

    println("\n${line()}")
    println("Conclusion")
    println(line())

    if (available.isEmpty()) {
        println("No successful responses, cannot compare model quality.")
        return
    }

    val prompt = buildString {
        appendLine("Сравни ответы трех моделей на один и тот же запрос.")
        appendLine("Запрос: $request")
        appendLine("Нужно кратко оценить:")
        appendLine("1) качество ответа")
        appendLine("2) скорость")
        appendLine("3) ресурсоемкость (токены и стоимость)")
        appendLine()
        appendLine("Сделай короткий вывод о различиях между моделями и где какую лучше использовать.")
        appendLine()
        results.forEach { r ->
            appendLine("Model: ${r.bench.model} (${r.bench.label})")
            appendLine("Time(ms): ${r.elapsedMs ?: -1}")
            appendLine("PromptTokens: ${r.promptTokens ?: -1}")
            appendLine("CompletionTokens: ${r.completionTokens ?: -1}")
            appendLine("TotalTokens: ${r.totalTokens ?: -1}")
            appendLine("CostUSD: ${formatMoney(r.estimatedCostUsd)}")
            appendLine("Answer:")
            appendLine(r.content ?: "<failed> ${r.error}")
            appendLine()
        }
    }

    val judgeModel = results.last().bench.model
    val verdict = runCatching {
        withSpinner("Judge analysis ($judgeModel)") {
            client.complete(
                messages = listOf(ChatMessage(role = "user", content = prompt)),
                model = judgeModel,
                temperature = 0.2,
            ).content
        }
    }

    if (verdict.isSuccess) {
        println(formatBlock(verdict.getOrNull().orEmpty()))
    } else {
        println("Judge failed: ${formatThrowable(verdict.exceptionOrNull())}")
    }
}

private fun printLinks(results: List<RunResult>) {
    println("\n${line()}")
    println("Links")
    println(line())
    results.forEach { r ->
        println("- ${r.bench.model}: ${r.bench.docUrl}")
    }
}

private fun estimateCostUsd(bench: ModelBench, promptTokens: Int?, completionTokens: Int?): Double? {
    if (bench.inputPer1M == null || bench.outputPer1M == null) return null
    if (promptTokens == null || completionTokens == null) return null
    val inputCost = (promptTokens / 1_000_000.0) * bench.inputPer1M
    val outputCost = (completionTokens / 1_000_000.0) * bench.outputPer1M
    return inputCost + outputCost
}

private fun formatMoney(value: Double?): String {
    if (value == null) return "n/a"
    return "$" + "%.6f".format(value)
}

private fun <T> withSpinner(label: String, block: () -> T): T {
    val running = AtomicBoolean(true)
    val spinner = Thread {
        val frames = charArrayOf('|', '/', '-', '\\')
        var i = 0
        while (running.get()) {
            print("\r$label ${frames[i % frames.size]}")
            System.out.flush()
            i++
            Thread.sleep(120)
        }
    }
    spinner.start()
    return try {
        block()
    } finally {
        running.set(false)
        spinner.join()
        print("\r$label done${" ".repeat(12)}\n")
        System.out.flush()
    }
}

private fun resolveRequest(args: Array<String>): String {
    if (args.isNotEmpty()) return args.joinToString(" ")
    val envPrompt = System.getenv("TASK")
    if (!envPrompt.isNullOrBlank()) return envPrompt
    return "Explain in 8-10 bullet points how to design a reliable URL shortener service."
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

private fun line(length: Int = 73): String = "=".repeat(length)
