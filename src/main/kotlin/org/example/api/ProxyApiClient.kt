package org.example.api

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlinx.coroutines.future.await
import org.example.config.AppConfig
import org.example.model.ChatMessage

data class CompletionResult(
    val content: String,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val totalTokens: Int?,
    val model: String?,
)

class ProxyApiClient(
    private val config: AppConfig,
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
) {
    suspend fun complete(
        messages: List<ChatMessage>,
        model: String,
        temperature: Double? = null,
    ): CompletionResult {
        val requestBody = buildRequestBody(messages, model, temperature)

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
        return parseResponse(response.body())
    }

    private fun buildRequestBody(messages: List<ChatMessage>, model: String, temperature: Double?): String {
        val serializedMessages = messages.joinToString(",") { message ->
            """{"role":"${escapeJson(message.role)}","content":"${escapeJson(message.content)}"}"""
        }
        val temperatureField = if (temperature == null) "" else ""","temperature":$temperature"""
        return """{"model":"${escapeJson(model)}","messages":[$serializedMessages]$temperatureField}"""
    }

    private fun parseResponse(json: String): CompletionResult {
        val content = extractMessageContent(json)
        val responseModel = extractTopLevelString(json, "model")
        val usageStart = json.indexOf("\"usage\"")
        val usageJson = if (usageStart >= 0) json.substring(usageStart) else json

        return CompletionResult(
            content = content.trim(),
            promptTokens = extractInt(usageJson, "prompt_tokens"),
            completionTokens = extractInt(usageJson, "completion_tokens"),
            totalTokens = extractInt(usageJson, "total_tokens"),
            model = responseModel,
        )
    }

    private fun extractMessageContent(json: String): String {
        val startAt = json.indexOf("\"message\"").let { if (it >= 0) it else 0 }
        val keyIndex = json.indexOf("\"content\"", startAt)
        if (keyIndex < 0) error("Unexpected response: $json")

        var i = keyIndex + "\"content\"".length
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != ':') error("Unexpected response: $json")
        i++
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') error("Unexpected response: $json")

        return parseJsonString(json, i)
    }

    private fun extractTopLevelString(json: String, key: String): String? {
        val keyIndex = json.indexOf("\"$key\"")
        if (keyIndex < 0) return null
        var i = keyIndex + key.length + 2
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != ':') return null
        i++
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') return null
        return parseJsonString(json, i)
    }

    private fun extractInt(json: String, key: String): Int? {
        val keyIndex = json.indexOf("\"$key\"")
        if (keyIndex < 0) return null
        var i = keyIndex + key.length + 2
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != ':') return null
        i++
        while (i < json.length && json[i].isWhitespace()) i++
        val start = i
        while (i < json.length && json[i].isDigit()) i++
        if (i == start) return null
        return json.substring(start, i).toIntOrNull()
    }

    private fun escapeJson(value: String): String {
        return buildString(value.length + 16) {
            value.forEach { ch ->
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
        }
    }

    private fun parseJsonString(source: String, quoteIndex: Int): String {
        val out = StringBuilder()
        var i = quoteIndex + 1
        while (i < source.length) {
            val ch = source[i]
            if (ch == '"') return out.toString()
            if (ch != '\\') {
                out.append(ch)
                i++
                continue
            }
            if (i + 1 >= source.length) error("Unexpected response: unterminated escape sequence")
            val esc = source[i + 1]
            when (esc) {
                '"', '\\', '/' -> out.append(esc)
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    if (i + 5 >= source.length) error("Unexpected response: invalid unicode escape")
                    val hex = source.substring(i + 2, i + 6)
                    val code = hex.toIntOrNull(16) ?: error("Unexpected response: invalid unicode escape")
                    out.append(code.toChar())
                    i += 4
                }
                else -> out.append(esc)
            }
            i += 2
        }
        error("Unexpected response: unterminated JSON string")
    }
}
