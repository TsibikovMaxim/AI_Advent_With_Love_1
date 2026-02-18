package org.example.api

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlinx.coroutines.future.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import org.example.config.AppConfig
import org.example.model.ChatMessage

data class CompletionOptions(
    val systemInstruction: String? = null,
    val maxTokens: Int? = null,
    val stop: List<String> = emptyList(),
)

class ProxyApiClient(
    private val config: AppConfig,
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
) {
    suspend fun complete(messages: List<ChatMessage>, options: CompletionOptions = CompletionOptions()): String {
        val requestBody = buildJsonObject {
            put("model", config.model)
            options.maxTokens?.let { put("max_tokens", it) }
            if (options.stop.isNotEmpty()) {
                put("stop", buildJsonArray {
                    options.stop.forEach { add(JsonPrimitive(it)) }
                })
            }
            put("messages", buildJsonArray {
                options.systemInstruction?.let { instruction ->
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", instruction)
                    })
                }
                messages.forEach { message ->
                    add(buildJsonObject {
                        put("role", message.role)
                        put("content", message.content)
                    })
                }
            })
        }.toString()

        val request = HttpRequest.newBuilder()
            .uri(URI.create(config.endpoint))
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody))
            .build()

        val response = httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString()).await()
        if (response.statusCode() !in 200..299) {
            error("API error ${response.statusCode()}: ${response.body()}")
        }

        val json = Json.parseToJsonElement(response.body()).jsonObject
        return json["choices"]
            ?.jsonArray
            ?.firstOrNull()
            ?.jsonObject
            ?.get("message")
            ?.jsonObject
            ?.get("content")
            ?.jsonPrimitive
            ?.content
            ?.takeIf { it.isNotBlank() }
            ?: error("Unexpected response: ${response.body()}")
    }
}
