package org.example.cli

import kotlinx.coroutines.*
import org.example.api.ProxyApiClient
import org.example.config.loadConfigOrThrow
import org.example.model.ChatMessage

fun main(args: Array<String>): Unit = runBlocking {
    runCatching {
        val config = loadConfigOrThrow()
        val client = ProxyApiClient(config)

        printHeader(config.model)

        val history = mutableListOf<ChatMessage>()
        val firstPrompt = resolvePrompt(args)
        if (!firstPrompt.isNullOrBlank()) {
            runTurn(client, history, firstPrompt)
        }

        while (true) {
            print("you> ")
            val input = readlnOrNull()?.trim() ?: break
            if (input.isBlank()) continue

            when (input.lowercase()) {
                "/exit", "exit", "quit", "/quit" -> break
                "/clear" -> {
                    history.clear()
                    println("History cleared.")
                    continue
                }
            }

            runTurn(client, history, input)
        }

        println("Bye.")
    }.onFailure { error ->
        System.err.println(error.message ?: "Unknown error")
    }
}

private suspend fun runTurn(
    client: ProxyApiClient,
    history: MutableList<ChatMessage>,
    userInput: String,
) {
    coroutineScope {
        history += ChatMessage(role = "user", content = userInput)
        val spinnerJob = launchSpinner()
        val result = runCatching { client.complete(history) }
        spinnerJob.cancel()
        clearSpinnerLine()
        result.onSuccess { answer ->
            history += ChatMessage(role = "assistant", content = answer)
            println("assistant> $answer")
        }.onFailure { error ->
            println("assistant> Error: ${error.message ?: "Request failed"}")
        }
    }
}

private fun resolvePrompt(args: Array<String>): String? {
    if (args.isNotEmpty()) return args.joinToString(" ")

    val envPrompt = System.getenv("PROMPT")
    if (!envPrompt.isNullOrBlank()) return envPrompt

    return null
}

private fun printHeader(model: String) {
    println("=== ProxyAPI Kotlin Chat CLI ===")
    println("model: $model")
    println("commands: /clear, /exit")
    println()
}

private fun CoroutineScope.launchSpinner(): Job = launch {
    val frames = listOf("|", "/", "-", "\\")
    var i = 0
    while (isActive) {
        val frame = frames[i % frames.size]
        print("\rassistant is thinking $frame")
        System.out.flush()
        i++
        delay(100)
    }
}

private fun clearSpinnerLine() {
    print("\r" + " ".repeat(40) + "\r")
    System.out.flush()
}
