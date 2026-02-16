package org.example.config

data class AppConfig(
    val apiKey: String,
    val model: String,
    val endpoint: String = "https://api.proxyapi.ru/openai/v1/chat/completions",
)

fun loadConfigOrThrow(): AppConfig {
    val apiKey = System.getenv("PROXYAPI_KEY")
        ?: error("Set PROXYAPI_KEY environment variable and try again.")

    val model = System.getenv("MODEL") ?: "gpt-5.1-codex-max"

    return AppConfig(
        apiKey = apiKey,
        model = model,
    )
}
