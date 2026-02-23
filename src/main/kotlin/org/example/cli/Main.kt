package org.example.cli

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.example.agent.AgentSession
import org.example.agent.ChatAgent
import org.example.api.ProxyApiClient
import org.example.config.loadConfigOrThrow

fun main(args: Array<String>): Unit = runBlocking {
    runCatching {
        val config = loadConfigOrThrow()
        val client = ProxyApiClient(config)
        val model = System.getenv("MODEL") ?: config.model
        val temperature = System.getenv("TEMPERATURE")?.toDoubleOrNull()
        val systemPrompt = resolveSystemPrompt(args)

        val agent = ChatAgent(
            apiClient = client,
            model = model,
            temperature = temperature,
        )

        var session = agent.createSession(systemPrompt)
        printHeader(model, session.sessionId, temperature)

        while (true) {
            print("you> ")
            val input = readlnOrNull()?.trim() ?: break
            if (input.isBlank()) continue

            when (input.lowercase()) {
                "/exit", "exit", "quit", "/quit" -> {
                    println("Dialog finished.")
                    break
                }
                "/new" -> {
                    session = agent.createSession(systemPrompt)
                    println("New session created: ${session.sessionId}")
                    continue
                }
                "/reset" -> {
                    session.reset(systemPrompt)
                    println("Current session history reset.")
                    continue
                }
                "/help" -> {
                    printHelp()
                    continue
                }
            }

            runTurn(session, input)
        }
    }.onFailure { error ->
        System.err.println("Error: ${error.message ?: "Unknown error"}")
    }
}

private suspend fun runTurn(session: AgentSession, userInput: String) {
    coroutineScope {
        val spinner = launchSpinner(this)
        val result = runCatching { session.send(userInput) }
        spinner.cancel()
        clearSpinnerLine()

        result.onSuccess { reply ->
            println("assistant> ${reply.content}")
        }.onFailure { error ->
            println("assistant> <failed> ${error.message ?: "request failed"}")
        }
    }
}

private fun resolveSystemPrompt(args: Array<String>): String? {
    if (args.isNotEmpty()) return args.joinToString(" ")
    val envValue = System.getenv("SYSTEM_PROMPT")
    return envValue?.takeIf { it.isNotBlank() }
}

private fun printHeader(model: String, sessionId: String, temperature: Double?) {
    println("========================================")
    println("LLM Agent CLI")
    println("========================================")
    println("model      : $model")
    println("sessionId  : $sessionId")
    println("temperature: ${temperature ?: "default"}")
    println("commands   : /help, /new, /reset, /exit")
    println()
}

private fun printHelp() {
    println("Commands:")
    println("  /new   - create new session")
    println("  /reset - clear current session history")
    println("  /exit  - finish dialog")
}

private fun launchSpinner(scope: CoroutineScope): Job = scope.launch(Dispatchers.Default) {
    val frames = listOf("|", "/", "-", "\\")
    var i = 0
    while (isActive) {
        print("\rassistant is thinking ${frames[i % frames.size]}")
        System.out.flush()
        i++
        delay(100)
    }
}

private fun clearSpinnerLine() {
    print("\r" + " ".repeat(40) + "\r")
    System.out.flush()
}
