package com.allen0125.tootspeak.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * Wire format spoken by a provider. Almost every vendor offers an OpenAI-compatible Chat
 * Completions endpoint; Claude is called through Anthropic's native Messages API.
 */
@Serializable
enum class AIWireProtocol(val title: String) {
    @SerialName("openAICompatible") OPENAI_COMPATIBLE("OpenAI 兼容"),
    @SerialName("anthropic") ANTHROPIC("Anthropic"),
}

/**
 * One of a provider's sites. Mainland China and international platforms use different hosts,
 * and an API key only works on the platform that issued it.
 */
data class AIEndpoint(val id: String, val name: String, val baseURL: String, val keyHint: String) {
    val isMainland: Boolean get() = id == "cn"
}

data class AIProviderPreset(
    val id: String,
    val name: String,
    val wire: AIWireProtocol,
    /** Used when the provider has a single site */
    val baseURL: String = "",
    /** Regional sites (or local servers); empty when there is only `baseURL` */
    val endpoints: List<AIEndpoint> = emptyList(),
    val endpointLabel: String = "区域",
    /** A sensible starting point; vendors rename models often, so Settings can fetch the live list. */
    val defaultModel: String,
    val keyRequired: Boolean,
    val note: String = "",
) {
    val defaultEndpoint: AIEndpoint?
        get() = endpoints.firstOrNull { it.isMainland == prefersMainland() } ?: endpoints.firstOrNull()

    val defaultBaseURL: String get() = defaultEndpoint?.baseURL ?: baseURL

    /** The site a base URL belongs to, or null for a custom / proxy URL. */
    fun endpoint(matching: String): AIEndpoint? {
        fun norm(s: String) = s.trim().lowercase().trimEnd('/')
        return endpoints.firstOrNull { norm(it.baseURL) == norm(matching) }
    }

    companion object {
        /** Devices set to mainland China start on the mainland site, everyone else on the international one. */
        fun prefersMainland(): Boolean = Locale.getDefault().country.equals("CN", ignoreCase = true)

        val custom = AIProviderPreset(
            id = "custom", name = "自定义", wire = AIWireProtocol.OPENAI_COMPATIBLE, defaultModel = "",
            keyRequired = false, note = "任何兼容 OpenAI 或 Anthropic 接口的服务、代理或自建网关",
        )

        /** Base URLs as documented by each vendor (same list as the iOS app). */
        val all: List<AIProviderPreset> = listOf(
            AIProviderPreset(
                "anthropic", "Claude", AIWireProtocol.ANTHROPIC, baseURL = "https://api.anthropic.com",
                defaultModel = "claude-opus-5-5", keyRequired = true, note = "在 platform.claude.com 创建 API Key",
            ),
            AIProviderPreset(
                "openai", "OpenAI", AIWireProtocol.OPENAI_COMPATIBLE, baseURL = "https://api.openai.com/v1",
                defaultModel = "gpt-6.1-sol", keyRequired = true, note = "在 platform.openai.com 创建 API Key",
            ),
            AIProviderPreset(
                "gemini", "Gemini", AIWireProtocol.OPENAI_COMPATIBLE,
                baseURL = "https://generativelanguage.googleapis.com/v1beta/openai",
                defaultModel = "gemini-3.8-flash", keyRequired = true, note = "在 Google AI Studio 创建 API Key",
            ),
            AIProviderPreset(
                "grok", "Grok", AIWireProtocol.OPENAI_COMPATIBLE, baseURL = "https://api.x.ai/v1",
                defaultModel = "grok-4.7", keyRequired = true, note = "在 console.x.ai 创建 API Key",
            ),
            AIProviderPreset(
                "deepseek", "DeepSeek", AIWireProtocol.OPENAI_COMPATIBLE, baseURL = "https://api.deepseek.com",
                defaultModel = "deepseek-flash", keyRequired = true,
                note = "在 platform.deepseek.com 创建 API Key；DeepSeek 只有这一个接口地址，国内外通用",
            ),
            AIProviderPreset(
                "kimi", "Kimi（月之暗面）", AIWireProtocol.OPENAI_COMPATIBLE,
                endpoints = listOf(
                    AIEndpoint("cn", "中国大陆", "https://api.moonshot.cn/v1", "在 platform.kimi.com 创建 API Key"),
                    AIEndpoint("global", "海外", "https://api.moonshot.ai/v1", "在 platform.kimi.ai 创建 API Key"),
                ),
                defaultModel = "kimi-k3.1-pro", keyRequired = true,
            ),
            AIProviderPreset(
                "glm", "GLM（智谱 / Z.ai）", AIWireProtocol.OPENAI_COMPATIBLE,
                endpoints = listOf(
                    AIEndpoint("cn", "中国大陆", "https://open.bigmodel.cn/api/paas/v4", "在智谱开放平台 bigmodel.cn 创建 API Key"),
                    AIEndpoint("global", "海外", "https://api.z.ai/api/paas/v4", "在 z.ai 创建 API Key"),
                ),
                defaultModel = "glm-5", keyRequired = true,
            ),
            AIProviderPreset(
                "qwen", "通义千问（阿里云百炼）", AIWireProtocol.OPENAI_COMPATIBLE,
                endpoints = listOf(
                    AIEndpoint("cn", "中国大陆", "https://dashscope.aliyuncs.com/compatible-mode/v1", "在阿里云百炼（北京地域）创建 API Key"),
                    AIEndpoint("global", "国际", "https://dashscope-intl.aliyuncs.com/compatible-mode/v1", "在 Alibaba Cloud Model Studio（新加坡地域）创建 API Key"),
                    AIEndpoint("us", "美国", "https://dashscope-us.aliyuncs.com/compatible-mode/v1", "在 Alibaba Cloud Model Studio（美国弗吉尼亚地域）创建 API Key"),
                ),
                defaultModel = "qwen-plus", keyRequired = true,
            ),
            AIProviderPreset(
                "doubao", "豆包（火山方舟 / BytePlus）", AIWireProtocol.OPENAI_COMPATIBLE,
                endpoints = listOf(
                    AIEndpoint("cn", "中国大陆", "https://ark.cn-beijing.volces.com/api/v3", "在火山方舟控制台创建 API Key；模型填写模型 ID 或推理接入点 ID"),
                    AIEndpoint("global", "海外", "https://ark.ap-southeast.bytepluses.com/api/v3", "在 BytePlus ModelArk 创建 API Key；模型填写模型 ID 或推理接入点 ID"),
                ),
                defaultModel = "", keyRequired = true,
            ),
            AIProviderPreset(
                "openrouter", "OpenRouter", AIWireProtocol.OPENAI_COMPATIBLE, baseURL = "https://openrouter.ai/api/v1",
                defaultModel = "openrouter/auto", keyRequired = true, note = "一个 Key 访问多家模型",
            ),
            AIProviderPreset(
                "siliconflow", "硅基流动 / SiliconFlow", AIWireProtocol.OPENAI_COMPATIBLE,
                endpoints = listOf(
                    AIEndpoint("cn", "中国大陆", "https://api.siliconflow.cn/v1", "在 cloud.siliconflow.cn 创建 API Key；点「获取模型」从列表中选择"),
                    AIEndpoint("global", "海外", "https://api.siliconflow.com/v1", "在 cloud.siliconflow.com 创建 API Key；点「获取模型」从列表中选择"),
                ),
                defaultModel = "", keyRequired = true,
            ),
            AIProviderPreset(
                "ollama", "Ollama / LM Studio（本地）", AIWireProtocol.OPENAI_COMPATIBLE,
                endpoints = listOf(
                    AIEndpoint("ollama", "Ollama", "http://localhost:11434/v1", "局域网内的电脑请把 localhost 换成它的 IP"),
                    AIEndpoint("lmstudio", "LM Studio", "http://localhost:1234/v1", "局域网内的电脑请把 localhost 换成它的 IP"),
                ),
                endpointLabel = "本地服务", defaultModel = "", keyRequired = false,
            ),
            custom,
        )

        fun preset(id: String): AIProviderPreset = all.firstOrNull { it.id == id } ?: custom
    }
}

/** Per-provider settings the learner can edit (the API key lives in the Keystore-backed vault). */
@Serializable
data class AIProviderConfig(
    val baseURL: String,
    val model: String,
    val wire: AIWireProtocol,
    /** Ask OpenAI-compatible providers for `response_format: json_object` */
    val jsonMode: Boolean = true,
)

/** Everything a request needs, resolved from the settings. */
data class ResolvedAIConfig(
    val providerID: String,
    val providerName: String,
    val wire: AIWireProtocol,
    val baseURL: String,
    val model: String,
    val apiKey: String,
    val jsonMode: Boolean,
) {
    val recipient: AIRecipient get() = AIRecipient(providerID, baseURL)
}

@Serializable
data class AIRecipient(val providerID: String, val baseURL: String) {
    val name: String get() = AIProviderPreset.preset(providerID).name
}

/** The learner's consent to send lesson text to one recipient (provider + base URL). */
@Serializable
data class LessonSharingGrant(val id: String, val recipient: AIRecipient, val automaticImports: Boolean = false)
