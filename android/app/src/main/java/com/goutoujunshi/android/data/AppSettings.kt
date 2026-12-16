package com.goutoujunshi.android.data

import android.content.Context
import android.content.SharedPreferences
import com.goutoujunshi.android.model.SupportedApps

data class ProviderPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val defaultModel: String
)

object ProviderPresets {
    val ALL = listOf(
        ProviderPreset(
            id = "deepseek",
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat"
        ),
        ProviderPreset(
            id = "siliconflow",
            name = "硅基流动",
            baseUrl = "https://api.siliconflow.cn/v1",
            defaultModel = "deepseek-ai/DeepSeek-V3"
        ),
        ProviderPreset(
            id = "qwen",
            name = "通义千问",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-plus"
        ),
        ProviderPreset(
            id = "doubao",
            name = "豆包 (火山方舟)",
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3",
            defaultModel = "doubao-1-5-pro-32k-250115"
        ),
        ProviderPreset(
            id = "zhipu",
            name = "智谱 GLM",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-flash"
        ),
        ProviderPreset(
            id = "kimi",
            name = "Kimi",
            baseUrl = "https://api.moonshot.cn/v1",
            defaultModel = "moonshot-v1-8k"
        ),
        ProviderPreset(
            id = "gemini",
            name = "Gemini",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            defaultModel = "gemini-2.5-flash"
        ),
        ProviderPreset(
            id = "openai",
            name = "OpenAI",
            baseUrl = "https://api.openai.com/v1",
            defaultModel = "gpt-4.1-mini"
        ),
        ProviderPreset(
            id = "custom",
            name = "自定义接口",
            baseUrl = "",
            defaultModel = ""
        )
    )
}

class AppSettings(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("goutoujunshi_settings", Context.MODE_PRIVATE)

    var apiBaseUrl: String
        get() = prefs.getString(KEY_API_BASE_URL, ProviderPresets.ALL.first().baseUrl) ?: ""
        set(value) = prefs.edit().putString(KEY_API_BASE_URL, value.trim()).apply()

    var apiKey: String
        get() = prefs.getString(KEY_API_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_API_KEY, value.trim()).apply()

    var modelName: String
        get() = prefs.getString(KEY_MODEL_NAME, ProviderPresets.ALL.first().defaultModel) ?: ""
        set(value) = prefs.edit().putString(KEY_MODEL_NAME, value.trim()).apply()

    var overlayAlwaysVisible: Boolean
        get() = prefs.getBoolean(KEY_OVERLAY_ALWAYS_VISIBLE, false)
        set(value) = prefs.edit().putBoolean(KEY_OVERLAY_ALWAYS_VISIBLE, value).apply()

    var autoAnalyzeOnOpen: Boolean
        get() = prefs.getBoolean(KEY_AUTO_ANALYZE_ON_OPEN, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_ANALYZE_ON_OPEN, value).apply()

    var proactivePreference: String
        get() = prefs.getString(KEY_PROACTIVE_PREF, "均衡自然") ?: "均衡自然"
        set(value) = prefs.edit().putString(KEY_PROACTIVE_PREF, value).apply()

    var enabledPackages: Set<String>
        get() {
            val saved = prefs.getStringSet(KEY_ENABLED_PACKAGES, null)
            return saved?.toSet() ?: SupportedApps.ALL.filter { it.defaultEnabled }
                .map { it.packageName }
                .toSet()
        }
        set(value) = prefs.edit().putStringSet(KEY_ENABLED_PACKAGES, value.toSet()).apply()

    fun isPackageEnabled(packageName: String): Boolean {
        return enabledPackages.contains(packageName)
    }

    fun setPackageEnabled(packageName: String, enabled: Boolean) {
        val current = enabledPackages.toMutableSet()
        if (enabled) current.add(packageName) else current.remove(packageName)
        enabledPackages = current
    }

    companion object {
        private const val KEY_API_BASE_URL = "api_base_url"
        private const val KEY_API_KEY = "api_key"
        private const val KEY_MODEL_NAME = "model_name"
        private const val KEY_OVERLAY_ALWAYS_VISIBLE = "overlay_always_visible"
        private const val KEY_AUTO_ANALYZE_ON_OPEN = "auto_analyze_on_open"
        private const val KEY_PROACTIVE_PREF = "proactive_pref"
        private const val KEY_ENABLED_PACKAGES = "enabled_packages"
    }
}
