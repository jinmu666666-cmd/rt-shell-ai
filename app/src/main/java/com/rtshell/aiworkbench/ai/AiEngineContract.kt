package com.rtshell.aiworkbench.ai

data class AiRequest(
    val messages: List<Pair<String, String>>,
    val systemPrompt: String = "",
    val model: String = "",
    val temperature: Double = 0.7,
    val maxTokens: Int = 2048,
    val stream: Boolean = true,
    val jsonMode: Boolean = false,
    val imageBase64: String? = null,
    val imageMimeType: String = "image/jpeg"
)

sealed class AiStreamEvent {
    data class Delta(val text: String) : AiStreamEvent()
    data class Completed(
        val fullText: String,
        val ttftMs: Long,
        val totalMs: Long,
        val promptTokens: Int,
        val completionTokens: Int,
        val keyLabel: String
    ) : AiStreamEvent()
    data class Error(
        val statusCode: Int,
        val message: String,
        val retryable: Boolean
    ) : AiStreamEvent()
}

data class ConnectionTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val statusCode: Int,
    val message: String,
    val fetchedModels: List<String> = emptyList()
)
