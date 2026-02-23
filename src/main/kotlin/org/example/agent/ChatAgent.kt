package org.example.agent

import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.example.api.CompletionResult
import org.example.api.ProxyApiClient
import org.example.model.ChatMessage

data class AgentReply(
    val content: String,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
    val model: String?,
)

class ChatAgent(
    private val apiClient: ProxyApiClient,
    private val model: String,
    private val temperature: Double? = null,
) {
    fun createSession(systemPrompt: String? = null): AgentSession {
        val initialHistory = mutableListOf<ChatMessage>()
        if (!systemPrompt.isNullOrBlank()) {
            initialHistory += ChatMessage(role = "system", content = systemPrompt)
        }
        return AgentSession(
            sessionId = UUID.randomUUID().toString(),
            apiClient = apiClient,
            model = model,
            temperature = temperature,
            history = initialHistory,
        )
    }
}

class AgentSession internal constructor(
    val sessionId: String,
    private val apiClient: ProxyApiClient,
    private val model: String,
    private val temperature: Double?,
    private val history: MutableList<ChatMessage>,
) {
    private val lock = Mutex()

    suspend fun send(userInput: String): AgentReply = lock.withLock {
        if (userInput.isBlank()) error("Input cannot be blank.")

        history += ChatMessage(role = "user", content = userInput)
        val completion: CompletionResult = apiClient.complete(
            messages = history.toList(),
            model = model,
            temperature = temperature,
        )
        history += ChatMessage(role = "assistant", content = completion.content)

        AgentReply(
            content = completion.content,
            promptTokens = completion.promptTokens,
            completionTokens = completion.completionTokens,
            totalTokens = completion.totalTokens,
            model = completion.model ?: model,
        )
    }

    suspend fun reset(systemPrompt: String? = null) = lock.withLock {
        history.clear()
        if (!systemPrompt.isNullOrBlank()) {
            history += ChatMessage(role = "system", content = systemPrompt)
        }
    }

    suspend fun messageCount(): Int = lock.withLock { history.size }
}
