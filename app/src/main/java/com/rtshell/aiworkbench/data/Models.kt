package com.rtshell.aiworkbench.data

enum class ApiProtocol {
    OPENAI,
    ANTHROPIC,
    LOCAL_HTTP,
    LOCAL_GGUF_SLOT
}

data class ApiKeyEntry(
    val id: String,
    val label: String,
    val secret: String,
    val enabled: Boolean = true,
    val lastStatus: String = "未测试",
    val lastLatencyMs: Long = 0L
)

data class AiProviderConfig(
    val id: String,
    val name: String,
    val protocol: ApiProtocol,
    val baseUrl: String,
    val keys: List<ApiKeyEntry> = emptyList(),
    val activeKeyId: String? = null,
    val autoFailover: Boolean = true,
    val models: List<String> = emptyList(),
    val selectedModel: String = "",
    val isBuiltIn: Boolean = false,
    val localModelPath: String = ""
)

data class ChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis(),
    val providerName: String = "",
    val modelName: String = "",
    val latencyMs: Long = 0L,
    val ttftMs: Long = 0L,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0
)

data class ChatSession(
    val id: String,
    val title: String,
    val messages: List<ChatMessage> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class PromptTemplate(
    val id: String,
    val name: String,
    val category: String,
    val systemPrompt: String,
    val isBuiltIn: Boolean = false
)

data class ProxySettings(
    val enabled: Boolean = true,
    val port: Int = 18080,
    val requireToken: Boolean = false,
    val localToken: String = ""
)

data class RequestLogEntry(
    val id: String,
    val timestamp: Long,
    val source: String,
    val providerName: String,
    val keyLabel: String,
    val model: String,
    val protocol: String,
    val statusCode: Int,
    val latencyMs: Long,
    val ttftMs: Long = 0L,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val error: String? = null
)

data class TaskSettings(
    val defaultGoal: String = "赢下比赛",
    val aiAllowedScripts: Set<String> = emptySet(),
    val recordTrainingData: Boolean = true
)

data class TrainingRecord(
    val id: String,
    val timestamp: Long = System.currentTimeMillis(),
    val taskType: String,
    val goal: String,
    val inputContext: String,
    val aiOutput: String,
    val actionTaken: String = "",
    val toolOutput: String = ""
)

object BuiltInPresets {
    fun defaultProviders(): List<AiProviderConfig> = listOf(
        AiProviderConfig(
            id = "preset-openai",
            name = "OpenAI",
            protocol = ApiProtocol.OPENAI,
            baseUrl = "https://api.openai.com/v1",
            models = listOf("gpt-4o", "gpt-4o-mini", "o3-mini"),
            selectedModel = "gpt-4o-mini",
            isBuiltIn = true
        ),
        AiProviderConfig(
            id = "preset-anthropic",
            name = "Anthropic",
            protocol = ApiProtocol.ANTHROPIC,
            baseUrl = "https://api.anthropic.com",
            models = listOf("claude-3-7-sonnet-20250219", "claude-3-5-haiku-20241022"),
            selectedModel = "claude-3-7-sonnet-20250219",
            isBuiltIn = true
        ),
        AiProviderConfig(
            id = "preset-deepseek",
            name = "DeepSeek",
            protocol = ApiProtocol.OPENAI,
            baseUrl = "https://api.deepseek.com/v1",
            models = listOf("deepseek-chat", "deepseek-reasoner"),
            selectedModel = "deepseek-chat",
            isBuiltIn = true
        ),
        AiProviderConfig(
            id = "preset-custom-relay",
            name = "Custom OpenAI Relay",
            protocol = ApiProtocol.OPENAI,
            baseUrl = "https://your-relay.example.com/v1",
            models = listOf("gpt-4o-mini"),
            selectedModel = "gpt-4o-mini",
            isBuiltIn = true
        ),
        AiProviderConfig(
            id = "preset-local-ollama",
            name = "Local Ollama",
            protocol = ApiProtocol.LOCAL_HTTP,
            baseUrl = "http://127.0.0.1:11434",
            models = listOf("qwen2.5-coder:7b", "llama3.1:8b"),
            selectedModel = "qwen2.5-coder:7b",
            isBuiltIn = true
        ),
        AiProviderConfig(
            id = "preset-local-llama-server",
            name = "Local llama-server",
            protocol = ApiProtocol.LOCAL_HTTP,
            baseUrl = "http://127.0.0.1:8080",
            models = listOf("local-model"),
            selectedModel = "local-model",
            isBuiltIn = true
        ),
        AiProviderConfig(
            id = "preset-local-gguf-slot",
            name = "Dedicated Local GGUF Slot",
            protocol = ApiProtocol.LOCAL_GGUF_SLOT,
            baseUrl = "",
            models = listOf("dedicated-gguf"),
            selectedModel = "dedicated-gguf",
            isBuiltIn = true,
            localModelPath = "/data/local/tmp/models/dedicated-model.gguf"
        )
    )

    fun defaultPromptTemplates(): List<PromptTemplate> = listOf(
        PromptTemplate(
            id = "tpl-crash-stack",
            name = "崩溃堆栈分析",
            category = "诊断",
            systemPrompt = "你是资深 Android 系统与 Native 崩溃分析专家。请根据用户提供的 Tombstone/Java/ANR 堆栈日志，定位根因、关键帧、可能触发路径与修复建议，输出结构化结论。",
            isBuiltIn = true
        ),
        PromptTemplate(
            id = "tpl-logcat-audit",
            name = "Logcat异常排查",
            category = "日志",
            systemPrompt = "你是 Android Logcat 诊断专家。请过滤无关噪音，提炼 FATAL/ERROR/ANR/Binder/SELinux 异常线索，并给出可执行的 adb/shell 复现与验证命令。",
            isBuiltIn = true
        ),
        PromptTemplate(
            id = "tpl-shell-debug",
            name = "Shell脚本排错",
            category = "脚本",
            systemPrompt = "你是 Android/Linux Shell 专家（熟悉 sh/ash/bash/busybox/toybox）。请检查脚本语法、引号转义、权限、SELinux 上下文及路径兼容性问题，并给出修正后的安全脚本。",
            isBuiltIn = true
        ),
        PromptTemplate(
            id = "tpl-security-audit",
            name = "安全体检报告",
            category = "安全",
            systemPrompt = "你是移动应用防御性安全审计专家。请基于 Manifest、导出组件、权限、网络配置与日志信息，评估潜在风险并给出合规加固建议（仅做防御性审计）。",
            isBuiltIn = true
        ),
        PromptTemplate(
            id = "tpl-general-assistant",
            name = "通用助手",
            category = "通用",
            systemPrompt = "你是 AI游戏脚本 工作台内置的开发者助手，回答应简洁、准确、可直接落地执行。",
            isBuiltIn = true
        )
    )
}
