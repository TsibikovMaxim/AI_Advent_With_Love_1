package org.example.api

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import org.example.config.AppConfig
import org.example.model.ChatMessage

class ProxyApiClient(
    private val config: AppConfig,
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
) {
    fun complete(messages: List<ChatMessage>, temperature: Double? = null): String {
        val requestBody = buildRequestBody(messages, temperature)

        val request = HttpRequest.newBuilder()
            .uri(URI.create(config.endpoint))
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(requestBody))
            .build()

        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("API error ${response.statusCode()}: ${response.body()}")
        }
        return extractContent(response.body())
    }

    private fun buildRequestBody(messages: List<ChatMessage>, temperature: Double?): String {
        val serializedMessages = messages.joinToString(",") { message ->
            """{"role":"${escapeJson(message.role)}","content":"${escapeJson(message.content)}"}"""
        }
        val temperatureField = if (temperature == null) "" else ""","temperature":$temperature"""
        return """{"model":"${escapeJson(config.model)}","messages":[$serializedMessages]$temperatureField}"""
    }

    private fun extractContent(json: String): String {
        val startAt = json.indexOf("\"message\"").let { if (it >= 0) it else 0 }
        val keyIndex = json.indexOf("\"content\"", startAt)
        if (keyIndex < 0) error("Unexpected response: $json")

        var i = keyIndex + "\"content\"".length
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != ':') error("Unexpected response: $json")
        i++
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') error("Unexpected response: $json")

        val content = parseJsonString(json, i)
        return content.trim().ifBlank { error("Empty model response: $json") }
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
