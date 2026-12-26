package com.kim.myhealth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 模型设置：密钥与配置保存在 Android Keystore 加密的 SharedPreferences 中。
 * 默认 DeepSeek，兼容任何 OpenAI Chat Completions 协议的服务。
 */
data class ModelConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String = "",
    val model: String = DEEPSEEK_FLASH,
    val temperature: Double = 0.3,
) {
    val hasKey: Boolean get() = apiKey.isNotBlank()

    companion object {
        const val DEFAULT_BASE_URL = "https://api.deepseek.com"
        const val DEEPSEEK_FLASH = "deepseek-flash"
        const val DEEPSEEK_V4_PRO = "deepseek-v4-pro"
        /** 仅在尚未从服务端拉取模型列表时显示的本地预设 */
        val PRESET_MODELS = listOf(DEEPSEEK_FLASH, DEEPSEEK_V4_PRO)
    }
}

object ModelSettings {

    private const val FILE_NAME = "model_settings_secure"

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        FILE_NAME,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun load(context: Context): ModelConfig = try {
        val p = prefs(context)
        val savedModel = p.getString("model", ModelConfig.DEEPSEEK_FLASH) ?: ModelConfig.DEEPSEEK_FLASH
        ModelConfig(
            baseUrl = p.getString("baseUrl", ModelConfig.DEFAULT_BASE_URL) ?: ModelConfig.DEFAULT_BASE_URL,
            apiKey = p.getString("apiKey", "") ?: "",
            // 旧版默认 deepseek-chat / deepseek-reasoner 已于 2026-07-24 下线，自动迁移到 deepseek-flash
            model = if (savedModel in listOf("deepseek-chat", "deepseek-reasoner")) ModelConfig.DEEPSEEK_FLASH else savedModel,
            temperature = p.getString("temperature", "0.3")?.toDoubleOrNull() ?: 0.3,
        )
    } catch (e: Exception) {
        // Keystore 被系统重置（例如覆盖安装 / 恢复出厂）时降级为空配置，避免启动崩溃
        ModelConfig()
    }

    fun save(context: Context, config: ModelConfig): Boolean = try {
        prefs(context).edit()
            .putString("baseUrl", config.baseUrl.trim().trimEnd('/'))
            .putString("apiKey", config.apiKey.trim())
            .putString("model", config.model.trim())
            .putString("temperature", config.temperature.coerceIn(0.0, 2.0).toString())
            .apply()
        true
    } catch (e: Exception) {
        false
    }

    fun clearKey(context: Context) {
        runCatching { prefs(context).edit().remove("apiKey").apply() }
    }

    /** 归一化 Base URL：DeepSeek 官方 OpenAI 格式无需 /v1，同时兼容用户填 /v1 或旧地址 */
    private fun normalizedBase(baseUrlInput: String): String {
        var base = baseUrlInput.trim().trimEnd('/')
        if (base.isEmpty()) base = ModelConfig.DEFAULT_BASE_URL
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            base = "https://$base"
        }
        if (base.endsWith("/chat/completions")) base = base.removeSuffix("/chat/completions").trimEnd('/')
        if (base.endsWith("/models")) base = base.removeSuffix("/models").trimEnd('/')
        return base
    }

    /** 把用户输入归一化成 .../chat/completions 的完整地址 */
    fun completionsUrl(baseUrlInput: String): String {
        val base = normalizedBase(baseUrlInput)
        if (base.contains("api.deepseek.com")) return "https://api.deepseek.com/chat/completions"
        if (!base.endsWith("/v1")) return "$base/v1/chat/completions"
        return "$base/chat/completions"
    }

    /** 模型列表端点：GET /models（DeepSeek 官方端点，也兼容标准 OpenAI /v1/models） */
    fun modelsUrl(baseUrlInput: String): String {
        val base = normalizedBase(baseUrlInput)
        if (base.contains("api.deepseek.com")) return "https://api.deepseek.com/models"
        return if (base.endsWith("/v1")) "$base/models" else "$base/v1/models"
    }
}
