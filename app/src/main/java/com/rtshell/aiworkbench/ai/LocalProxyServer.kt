package com.rtshell.aiworkbench.ai

import com.rtshell.aiworkbench.data.ConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

class LocalProxyServer(
    private val repo: ConfigRepository,
    private val router: UnifiedAiRouter
) {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _boundAddress = MutableStateFlow("")
    val boundAddress: StateFlow<String> = _boundAddress.asStateFlow()

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    private var acceptJob: Job? = null

    @Synchronized
    fun start(port: Int = repo.proxySettings.value.port): Result<Unit> {
        if (_isRunning.value && serverSocket?.isClosed == false) {
            return Result.success(Unit)
        }
        return runCatching {
            val loopback = InetAddress.getByName("127.0.0.1")
            val ss = ServerSocket(port, 32, loopback)
            serverSocket = ss
            val actualPort = ss.localPort
            _boundAddress.value = "127.0.0.1:$actualPort"
            _isRunning.value = true

            val newScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope = newScope
            acceptJob = newScope.launch {
                while (_isRunning.value && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        newScope.launch { handleClient(client) }
                    } catch (_: Exception) {
                        if (!_isRunning.value || ss.isClosed) break
                    }
                }
            }
        }.onFailure {
            stop()
        }
    }

    @Synchronized
    fun stop() {
        _isRunning.value = false
        _boundAddress.value = ""
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        scope?.cancel()
        scope = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 120_000
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()

            val requestLine = readLineAscii(input) ?: return
            val parts = requestLine.trim().split(" ")
            if (parts.size < 2) {
                writeJsonResponse(output, 400, errorJson("Invalid HTTP request line"))
                return
            }
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore("?")

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineAscii(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim()
                    headers[key] = value
                }
            }

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
                writeJsonResponse(output, 413, errorJson("Request body too large"))
                return
            }
            val bodyBytes = if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
            val bodyText = String(bodyBytes, Charsets.UTF_8)

            // Optional local auth token check (skip for /health)
            val proxyCfg = repo.proxySettings.value
            if (rawPath != "/health" && proxyCfg.requireToken && proxyCfg.localToken.isNotBlank()) {
                val auth = headers["authorization"].orEmpty()
                val expected = "Bearer ${proxyCfg.localToken}"
                if (auth != expected) {
                    writeJsonResponse(output, 401, errorJson("Unauthorized local proxy token"))
                    return
                }
            }

            when {
                method == "OPTIONS" -> {
                    val hdr = "HTTP/1.1 204 No Content\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Methods: GET, POST, OPTIONS\r\nAccess-Control-Allow-Headers: Content-Type, Authorization\r\nConnection: close\r\n\r\n"
                    output.write(hdr.toByteArray(Charsets.US_ASCII))
                    output.flush()
                }
                method == "GET" && rawPath == "/health" -> {
                    val active = repo.getActiveProvider()
                    val json = JSONObject().apply {
                        put("status", "ok")
                        put("address", _boundAddress.value)
                        put("provider", active?.name.orEmpty())
                        put("protocol", active?.protocol?.name.orEmpty())
                        put("model", active?.selectedModel.orEmpty())
                    }
                    writeJsonResponse(output, 200, json.toString())
                }

                method == "GET" && rawPath == "/v1/models" -> {
                    val active = repo.getActiveProvider()
                    val modelList = active?.models.orEmpty().ifEmpty {
                        listOfNotNull(active?.selectedModel?.takeIf { it.isNotBlank() })
                    }
                    val dataArr = JSONArray().apply {
                        modelList.forEach { m ->
                            put(JSONObject().apply {
                                put("id", m)
                                put("object", "model")
                                put("owned_by", active?.name ?: "ai-game-script")
                            })
                        }
                    }
                    val json = JSONObject().apply {
                        put("object", "list")
                        put("data", dataArr)
                    }
                    writeJsonResponse(output, 200, json.toString())
                }

                method == "POST" && rawPath == "/v1/chat/completions" -> {
                    handleChatCompletions(bodyText, output)
                }

                else -> {
                    writeJsonResponse(output, 404, errorJson("Not found: $method $rawPath"))
                }
            }
        }
    }

    private suspend fun handleChatCompletions(bodyText: String, output: OutputStream) {
        val reqObj = runCatching { JSONObject(bodyText) }.getOrElse {
            writeJsonResponse(output, 400, errorJson("Invalid JSON body"))
            return
        }

        val activeProvider = repo.getActiveProvider()
        val reqModel = reqObj.optString("model", "").ifBlank { activeProvider?.selectedModel.orEmpty() }
        val temperature = reqObj.optDouble("temperature", 0.7)
        val maxTokens = reqObj.optInt("max_tokens", 2048)
        val stream = reqObj.optBoolean("stream", false)
        val jsonMode = reqObj.optJSONObject("response_format")?.optString("type") == "json_object"

        val msgArr = reqObj.optJSONArray("messages") ?: JSONArray()
        val systemParts = mutableListOf<String>()
        val chatMessages = mutableListOf<Pair<String, String>>()
        for (i in 0 until msgArr.length()) {
            val item = msgArr.optJSONObject(i) ?: continue
            val role = item.optCleanString("role", "user")
            val rawContent = item.opt("content")
            val content = when (rawContent) {
                is String -> rawContent
                is JSONArray -> buildString {
                    for (j in 0 until rawContent.length()) {
                        val part = rawContent.optJSONObject(j)
                        if (part != null && part.optCleanString("type") == "text") {
                            if (isNotEmpty()) append("\n")
                            append(part.optCleanString("text", ""))
                        }
                    }
                }
                else -> item.optCleanString("content", "")
            }
            if (role == "system") {
                if (content.isNotBlank()) systemParts.add(content)
            } else {
                chatMessages.add(role to content)
            }
        }

        val aiRequest = AiRequest(
            messages = chatMessages,
            systemPrompt = systemParts.joinToString("\n\n"),
            model = reqModel,
            temperature = temperature,
            maxTokens = maxTokens,
            stream = stream,
            jsonMode = jsonMode
        )

        val completionId = "chatcmpl-${UUID.randomUUID().toString().take(12)}"
        val created = System.currentTimeMillis() / 1000L

        if (!stream) {
            val result = router.completeChat(aiRequest, source = "PROXY")
            result.onSuccess { done ->
                val resp = JSONObject().apply {
                    put("id", completionId)
                    put("object", "chat.completion")
                    put("created", created)
                    put("model", reqModel)
                    put("choices", JSONArray().apply {
                        put(JSONObject().apply {
                            put("index", 0)
                            put("message", JSONObject().apply {
                                put("role", "assistant")
                                put("content", done.fullText)
                            })
                            put("finish_reason", "stop")
                        })
                    })
                    put("usage", JSONObject().apply {
                        put("prompt_tokens", done.promptTokens)
                        put("completion_tokens", done.completionTokens)
                        put("total_tokens", done.promptTokens + done.completionTokens)
                    })
                }
                writeJsonResponse(output, 200, resp.toString())
            }.onFailure { err ->
                writeJsonResponse(output, 502, errorJson(err.message ?: "Upstream AI error"))
            }
            return
        }

        // Streaming SSE mode
        var headersSent = false
        router.streamChat(aiRequest, source = "PROXY").collect { evt ->
            when (evt) {
                is AiStreamEvent.Delta -> {
                    if (!headersSent) {
                        writeSseHeaders(output)
                        headersSent = true
                    }
                    val chunk = JSONObject().apply {
                        put("id", completionId)
                        put("object", "chat.completion.chunk")
                        put("created", created)
                        put("model", reqModel)
                        put("choices", JSONArray().apply {
                            put(JSONObject().apply {
                                put("index", 0)
                                put("delta", JSONObject().apply {
                                    put("content", evt.text)
                                })
                                put("finish_reason", JSONObject.NULL)
                            })
                        })
                    }
                    writeSseData(output, chunk.toString())
                }

                is AiStreamEvent.Completed -> {
                    if (!headersSent) {
                        writeSseHeaders(output)
                        headersSent = true
                    }
                    val finalChunk = JSONObject().apply {
                        put("id", completionId)
                        put("object", "chat.completion.chunk")
                        put("created", created)
                        put("model", reqModel)
                        put("choices", JSONArray().apply {
                            put(JSONObject().apply {
                                put("index", 0)
                                put("delta", JSONObject())
                                put("finish_reason", "stop")
                            })
                        })
                        put("usage", JSONObject().apply {
                            put("prompt_tokens", evt.promptTokens)
                            put("completion_tokens", evt.completionTokens)
                            put("total_tokens", evt.promptTokens + evt.completionTokens)
                        })
                    }
                    writeSseData(output, finalChunk.toString())
                    writeSseData(output, "[DONE]")
                }

                is AiStreamEvent.Error -> {
                    if (!headersSent) {
                        val code = if (evt.statusCode in 400..599) evt.statusCode else 502
                        writeJsonResponse(output, code, errorJson(evt.message))
                    } else {
                        val errChunk = JSONObject().apply {
                            put("error", JSONObject().put("message", evt.message))
                        }
                        writeSseData(output, errChunk.toString())
                        writeSseData(output, "[DONE]")
                    }
                }
            }
        }
    }

    private fun writeSseHeaders(output: OutputStream) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun writeSseData(output: OutputStream, data: String) {
        output.write("data: $data\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun writeJsonResponse(output: OutputStream, statusCode: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val reason = when (statusCode) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Bad Gateway"
        }
        val header = buildString {
            append("HTTP/1.1 $statusCode $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun errorJson(message: String): String {
        return JSONObject().apply {
            put("error", JSONObject().apply {
                put("message", message)
                put("type", "proxy_error")
            })
        }.toString()
    }

    companion object {
        private const val MAX_BODY_BYTES = 20 * 1024 * 1024
    }

    private fun readLineAscii(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                baos.write(b)
            }
            b = input.read()
        }
        return String(baos.toByteArray(), Charsets.UTF_8)
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) buffer else buffer.copyOf(offset)
    }
}
