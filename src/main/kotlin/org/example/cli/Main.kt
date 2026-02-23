package org.example.cli

import org.example.api.ProxyApiClient
import org.example.config.loadConfigOrThrow
import org.example.model.ChatMessage
import kotlin.math.min

fun main(args: Array<String>) {
    runCatching {
        val config = loadConfigOrThrow()
        val client = ProxyApiClient(config)
        val task = resolveTask(args)
        val expectedAnswer = resolveExpectedAnswer()

        printHeader(config.model, task, expectedAnswer)

        val directPrompt = task
        val stepByStepPrompt = "$task\n\nInstruction: solve step by step."
        val promptForPromptRequest = """
            Create the best prompt for solving the task below accurately.
            Return only the final prompt text without explanations.

            Task:
            $task
        """.trimIndent()
        val expertsPrompt = """
            Solve the task below as an expert panel.
            Expert 1: analyst.
            Expert 2: engineer.
            Expert 3: critic.
            Each expert gives their solution and a short validation.
            Then provide a final consolidated answer.

            Task:
            $task
        """.trimIndent()
        val expertsFallbackPrompt = """
            Solve this task and return in this strict format:
            Analyst: <short reasoning + answer>
            Engineer: <short reasoning + answer>
            Critic: <short validation>
            Final: <single final answer>

            Task:
            $task
        """.trimIndent()

        val direct = runMethod(client, "1) Direct answer", directPrompt)
        val stepByStep = runMethod(client, "2) Step-by-step", stepByStepPrompt)

        val generatedPromptResult = requestCompletionSafe(client, promptForPromptRequest)
        val generatedPrompt = generatedPromptResult.getOrNull()
        val viaPrompt = if (generatedPrompt != null) {
            runMethod(client, "3) Generate prompt first", generatedPrompt)
        } else {
            MethodResult(
                title = "3) Generate prompt first",
                prompt = promptForPromptRequest,
                answer = null,
                error = "Prompt generation failed: ${formatThrowable(generatedPromptResult.exceptionOrNull())}",
            )
        }

        val experts = runMethodWithFallback(
            client = client,
            title = "4) Expert panel",
            prompt = expertsPrompt,
            fallbackPrompt = expertsFallbackPrompt,
        )

        val solutions = listOf(direct, stepByStep, viaPrompt, experts)
        runJudge(client, task, expectedAnswer, solutions)
    }.onFailure { error ->
        System.err.println("Fatal error: ${formatThrowable(error)}")
    }
}

private data class MethodResult(
    val title: String,
    val prompt: String,
    val answer: String?,
    val error: String?,
)

private fun runMethod(client: ProxyApiClient, title: String, prompt: String): MethodResult {
    println("\n${line()}")
    println("Running: $title")

    val result = requestCompletionSafe(client, prompt)
    return if (result.isSuccess) {
        val answer = result.getOrNull().orEmpty()
        println("Answer:")
        println(formatBlock(answer))
        MethodResult(title = title, prompt = prompt, answer = answer, error = null)
    } else {
        val err = formatThrowable(result.exceptionOrNull())
        println("Answer:")
        println(formatBlock("<failed> $err"))
        MethodResult(title = title, prompt = prompt, answer = null, error = err)
    }
}

private fun runMethodWithFallback(
    client: ProxyApiClient,
    title: String,
    prompt: String,
    fallbackPrompt: String,
): MethodResult {
    val first = runMethod(client, title, prompt)
    if (first.answer != null) return first

    println("Retry with fallback prompt")
    val fallback = requestCompletionSafe(client, fallbackPrompt)
    return if (fallback.isSuccess) {
        val answer = fallback.getOrNull().orEmpty()
        println("Answer (fallback):")
        println(formatBlock(answer))
        MethodResult(
            title = title,
            prompt = "$prompt\n\n[FALLBACK USED]\n$fallbackPrompt",
            answer = answer,
            error = null,
        )
    } else {
        val err = formatThrowable(fallback.exceptionOrNull())
        println("Answer (fallback):")
        println(formatBlock("<failed> $err"))
        MethodResult(
            title = title,
            prompt = "$prompt\n\n[FALLBACK FAILED]\n$fallbackPrompt",
            answer = null,
            error = "${first.error}; fallback: $err",
        )
    }
}

private fun requestCompletionSafe(client: ProxyApiClient, prompt: String): Result<String> {
    return runCatching {
        client.complete(listOf(ChatMessage(role = "user", content = prompt)))
    }
}

private fun resolveTask(args: Array<String>): String {
    if (args.isNotEmpty()) return args.joinToString(" ")
    val envTask = System.getenv("TASK")
    if (!envTask.isNullOrBlank()) return envTask
    return "Find the least positive number divisible by 6, 8, and 15."
}

private fun resolveExpectedAnswer(): String {
    val envExpected = System.getenv("EXPECTED_ANSWER")
    return if (envExpected.isNullOrBlank()) "120" else envExpected
}

private fun printHeader(model: String, task: String, expectedAnswer: String) {
    println(line())
    println("API Prompting Comparison")
    println(line())
    println("model: $model")
    println("task : $task")
    println("expected answer (for accuracy check): $expectedAnswer")
    println()
}

private fun runJudge(
    client: ProxyApiClient,
    task: String,
    expectedAnswer: String,
    results: List<MethodResult>,
) {
    val successful = results.filter { it.answer != null }
    if (successful.isEmpty()) {
        println("\n${line()}")
        println("LLM judge summary")
        println(line())
        println("Skipped: no successful method output.")
        return
    }

    val judgePrompt = buildString {
        appendLine("Compare solutions for one task.")
        appendLine("Task: $task")
        appendLine("Reference answer: $expectedAnswer")
        appendLine("Briefly answer:")
        appendLine("1) whether answers differ;")
        appendLine("2) which method is most accurate and why.")
        appendLine()
        successful.forEachIndexed { index, result ->
            appendLine("Method ${index + 1}: ${result.title}")
            appendLine(result.answer!!)
            appendLine()
        }
    }

    val verdictResult = requestCompletionSafe(client, judgePrompt)
    println("\n${line()}")
    println("Judge Opinion")
    println(line())
    if (verdictResult.isSuccess) {
        println(formatBlock(verdictResult.getOrNull().orEmpty()))
    } else {
        println("Judge failed: ${formatThrowable(verdictResult.exceptionOrNull())}")
    }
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
