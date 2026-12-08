package tw.nekomimi.nekogram.llm.utils

import org.json.JSONObject
import tw.nekomimi.nekogram.llm.preset.LlmPresetRegistry
import java.net.URI

object LlmModelUtil {

    private const val AIMLAPI_HOST = "api.aimlapi.com"
    private const val AIMLAPI_CHAT_MODEL_TYPE = "openai/chat-completions"

    private val gemma4ThoughtTagRegex = Regex(
        "<thought>.*?</thought>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    @JvmStatic
    fun getBaseModelName(model: String?): String {
        if (model.isNullOrBlank()) {
            return ""
        }
        return model.trim().substringAfterLast('/')
    }

    @JvmStatic
    fun isGPT5(model: String?): Boolean {
        val base = getBaseModelName(model).lowercase()
        return !base.startsWith("gpt-5.") && base.startsWith("gpt-5") && !base.contains("instant") && !base.contains("chat")
    }

    @JvmStatic
    fun isGemma4(model: String?): Boolean {
        val base = getBaseModelName(model).lowercase()
        return base.contains("gemma4") || base.contains("gemma-4")
    }

    @JvmStatic
    fun isGemini3(model: String?): Boolean {
        return getBaseModelName(model).lowercase().startsWith("gemini-3")
    }

    @JvmStatic
    fun isGeminiLegacy(model: String?): Boolean {
        val base = getBaseModelName(model).lowercase()
        return base.startsWith("gemini-2") || base.startsWith("gemini-3-") || base.startsWith("gemini-3.1")
    }

    @JvmStatic
    fun isDeepSeekV4(model: String?): Boolean {
        return getBaseModelName(model).lowercase().startsWith("deepseek-v4")
    }

    @JvmStatic
    fun isReasoning(model: String?): Boolean {
        return isOpenaiCompatibleReasoning(model) || isGemma4(model) || isDeepSeekV4(model)
    }

    @JvmStatic
    fun isOpenaiCompatibleReasoning(model: String?): Boolean {
        val base = getBaseModelName(model).lowercase()
        return base.contains("gemini") && base.contains("flash")
                || (base.startsWith("gpt-5") && !base.contains("instant") && !base.contains("chat"))
                || base.startsWith("gpt-oss")
                || base.startsWith("grok-4.3")
                || base.startsWith("glm-5")
                || base.startsWith("hy3")
                || base.startsWith("inkling")
                || base.startsWith("kimi-k2.5") || base.startsWith("kimi-k2.6") || base.startsWith("kimi-k3")
                || base.startsWith("nemotron-3")
                || base.startsWith("qwen3")
    }

    @JvmStatic
    fun getReasoningEffort(model: String?): String {
        val base = getBaseModelName(model).lowercase()
        return when {
            base.startsWith("gpt-oss") -> "low"
            base.startsWith("gpt-5.") -> "none"
            base.startsWith("gpt-5") -> "minimal"
            base.startsWith("gemini") && (base.endsWith("latest") || !isGeminiLegacy(model)) -> "minimal"
            isGemma4(model) -> "minimal"
            else -> "none"
        }
    }

    @JvmStatic
    fun applyReasoningParameters(requestJson: JSONObject, url: String?, model: String?) {
        if (!isReasoning(model)) {
            return
        }
        val providerPreset = when (url) {
            LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GEMINI) -> LlmPresetRegistry.GEMINI
            LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER) -> LlmPresetRegistry.OPENROUTER
            LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.VERCEL_AI_GATEWAY) -> LlmPresetRegistry.VERCEL_AI_GATEWAY
            else -> null
        }
        if (isGemma4(model) && providerPreset != LlmPresetRegistry.GEMINI) {
            return
        }
        applyReasoningParametersInternal(requestJson, providerPreset, model)
    }

    private fun applyReasoningParametersInternal(requestJson: JSONObject, providerPreset: Int?, model: String?) {
        if (providerPreset != null && applyReasoningParametersRouter(requestJson, providerPreset, model)) {
            return
        }
        applyReasoningParametersOriginal(requestJson, model)
    }

    private fun applyReasoningParametersOriginal(requestJson: JSONObject, model: String?) {
        if (isOpenaiCompatibleReasoning(model) || isGemma4(model)) {
            requestJson.put("reasoning_effort", getReasoningEffort(model))
        } else if (isDeepSeekV4(model)) {
            requestJson.put("thinking", JSONObject().put("type", "disabled"))
        }
    }

    private fun applyReasoningParametersRouter(requestJson: JSONObject, providerPreset: Int, model: String?): Boolean {
        val routerProvider = getRouterModelProvider(model) ?: return false
        return when (providerPreset) {
            LlmPresetRegistry.OPENROUTER -> {
                when (routerProvider) {
                    "google" -> {
                        requestJson.put("reasoning", JSONObject().put("effort", getReasoningEffort(model)))
                        return true
                    }
                    "openai" -> {
                        if (model?.contains("gpt-oss") ?: return false) {
                            requestJson.put("reasoning", JSONObject().put("effort", "minimal"))
                            return true
                        }
                    }
                }
                requestJson.put("reasoning", JSONObject().put("effort", "none"))
                true
            }
            LlmPresetRegistry.VERCEL_AI_GATEWAY -> {
                when (routerProvider) {
                    "google" -> {
                        val thinkingConfig = if (isGemini3(model)) {
                            JSONObject().put("thinkingLevel", "minimal")
                        } else {
                            JSONObject().put("thinkingBudget", 0)
                        }
                        putProviderOptions(
                            requestJson,
                            "google",
                            JSONObject().put("thinkingConfig", thinkingConfig)
                        )
                        return true
                    }
                    "deepseek" -> {
                        if (isDeepSeekV4(model)) {
                            putProviderOptions(
                                requestJson,
                                "deepseek",
                                JSONObject().put("thinking", JSONObject().put("type", "disabled"))
                            )
                            return true
                        }
                    }
                }
                putProviderOptions(
                    requestJson,
                    routerProvider,
                    JSONObject().put("reasoning", JSONObject().put("effort", "none"))
                )
                true
            }
            else -> false
        }
    }

    private fun getRouterModelProvider(model: String?): String? {
        if (model.isNullOrBlank() || !model.contains('/')) {
            return null
        }
        return model.trim().substringBefore('/').lowercase()
    }

    private fun putProviderOptions(requestJson: JSONObject, provider: String, options: JSONObject) {
        val providerOptions = requestJson.optJSONObject("providerOptions") ?: JSONObject().also {
            requestJson.put("providerOptions", it)
        }
        providerOptions.put(provider, options)
    }

    @JvmStatic
    fun supportsTemperature(model: String?): Boolean {
        val base = getBaseModelName(model).lowercase()
        return !base.startsWith("gpt-5") && (!base.startsWith("gemini") || isGeminiLegacy(model))
    }

    @JvmStatic
    fun stripModelsPrefix(models: List<String?>?): List<String> {
        if (models.isNullOrEmpty()) {
            return emptyList()
        }
        val out = LinkedHashSet<String>()
        for (model in models) {
            if (model == null) {
                continue
            }
            var id = model.trim()
            if (id.startsWith("models/")) {
                id = id.substring("models/".length)
            }
            if (id.isNotEmpty()) {
                out.add(id)
            }
        }
        return out.toList()
    }

    @JvmStatic
    fun isOpenRouterFreeModel(modelId: String?): Boolean {
        if (modelId.isNullOrBlank()) {
            return false
        }
        return modelId.trim().endsWith(":free", ignoreCase = true)
    }

    /**
     * AI/ML API lists every model type (image, video, speech, ...) under /models.
     * Returns the entry type usable with /chat/completions for that host, or null when no filtering is needed.
     */
    @JvmStatic
    fun getChatModelTypeFilter(baseUrl: String?): String? {
        if (baseUrl.isNullOrBlank()) {
            return null
        }
        val uri = try {
            URI(baseUrl.trim())
        } catch (e: Exception) {
            return null
        }
        val isAimlapi = uri.scheme.equals("https", ignoreCase = true)
                && uri.host.equals(AIMLAPI_HOST, ignoreCase = true)
        return if (isAimlapi) AIMLAPI_CHAT_MODEL_TYPE else null
    }

    @JvmStatic
    fun isModelTypeAccepted(requiredType: String?, modelType: String?): Boolean {
        return requiredType == null || requiredType == modelType?.trim()
    }

    @JvmStatic
    fun sanitizeResponse(model: String?, content: String?): String {
        if (content.isNullOrBlank()) {
            return ""
        }
        var sanitized = content.trim()
        if (isGemma4(model)) {
            sanitized = gemma4ThoughtTagRegex.replace(sanitized, "").trim()
        }
        return sanitized
    }
}
