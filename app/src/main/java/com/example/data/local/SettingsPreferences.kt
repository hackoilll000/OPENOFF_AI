package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.security.KeystoreManager
import com.example.domain.model.AccentPreset
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.ChatTemplateFormat
import com.example.domain.model.CodeBlockTheme
import com.example.domain.model.GraphicsMode
import com.example.domain.model.InferenceConfig
import com.example.domain.model.KvCacheType
import com.example.domain.model.MessageStyle
import com.example.domain.model.PowerMode
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.localVaultPrefs by preferencesDataStore(name = "localvault_settings")

data class AppSettings(
    val onboardingDone: Boolean = false,
    val lastSeenVersionCode: Int = 0,
    val vaultLocked: Boolean = false,
    val proMode: Boolean = false,
    val useVulkanGpu: Boolean = false,
    val powerMode: PowerMode = PowerMode.BALANCED,
    val themeMode: ThemeMode = ThemeMode.DARK, // Signature default: Gunmetal Cream
    val appearance: AppAppearanceConfig = AppAppearanceConfig(),
    val hapticsEnabled: Boolean = true,
    val soundEnabled: Boolean = false, // Opt-in OFF by default
    val soundVolume: Float = 0.65f,
    val pinnedSessionIds: Set<String> = emptySet(),
    val sessionDrafts: Map<String, String> = emptyMap(),
    val activeModelId: String? = null,
    val activeTtsModelId: String? = null,
    val activeSttModelId: String? = null,
    val activeVisionModelId: String? = null,
    val disableRamGuardrail: Boolean = false,
    val executionMemoryPolicy: com.example.domain.model.ExecutionMemoryPolicy =
        com.example.domain.model.ExecutionMemoryPolicy.MEMORY_SAVER,
    val ttsAutoUnload: Boolean = true,
    val lowRamAutoFallback: Boolean = true,
    val useSystemDefaultTts: Boolean = false,
    val useSystemDefaultStt: Boolean = false,
    val encryptedHfToken: String = "",
    val autoUpdateEnabled: Boolean = true,
    val lastUpdateCheckAtMs: Long = 0L,
    val notifiedUpdateVersionCode: Int = 0,
    val notifiedUpdateTag: String = "",
    val dismissedUpdateVersionCode: Int = 0,
    val updateHistoryJson: String = "[]",
    val inferenceConfig: InferenceConfig = InferenceConfig(),
) {
    val hfTokenPlain: String
        get() = if (encryptedHfToken.isBlank()) "" else KeystoreManager.decrypt(encryptedHfToken)
}

class SettingsPreferences(private val context: Context) {
    private object Keys {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val LAST_SEEN_VERSION = intPreferencesKey("last_seen_version")
        val VAULT_LOCKED = booleanPreferencesKey("vault_locked")
        val PRO_MODE = booleanPreferencesKey("pro_mode")
        val USE_VULKAN_GPU = booleanPreferencesKey("use_vulkan_gpu")
        val POWER_MODE = stringPreferencesKey("power_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val ACCENT_PRESET = stringPreferencesKey("accent_preset")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val FONT_SCALE = floatPreferencesKey("font_scale")
        val MESSAGE_STYLE = stringPreferencesKey("message_style")
        val CODE_THEME = stringPreferencesKey("code_theme")
        val SUBTLE_CHAT_TINT = booleanPreferencesKey("subtle_chat_tint")
        val GRAPHICS_MODE = stringPreferencesKey("graphics_mode")
        val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val SOUND_ENABLED = booleanPreferencesKey("sound_enabled")
        val SOUND_VOLUME = floatPreferencesKey("sound_volume")
        val PINNED_SESSIONS = stringPreferencesKey("pinned_sessions_csv")
        val DRAFT_PREFIX = "draft_enc_"
        val ACTIVE_MODEL_ID = stringPreferencesKey("active_model_id")
        val HF_TOKEN = stringPreferencesKey("hf_token_enc")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val TOP_P = floatPreferencesKey("top_p")
        val TOP_K = intPreferencesKey("top_k")
        val MIN_P = floatPreferencesKey("min_p")
        val REPEAT_PENALTY = floatPreferencesKey("repeat_penalty")
        val MAX_TOKENS = intPreferencesKey("max_tokens")
        val N_CTX = intPreferencesKey("n_ctx")
        val N_BATCH = intPreferencesKey("n_batch")
        val N_THREADS = intPreferencesKey("n_threads")
        val N_GPU_LAYERS = intPreferencesKey("n_gpu_layers")
        val KV_TYPE = stringPreferencesKey("kv_type")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt_enc")
        val THINKING_MODE = booleanPreferencesKey("thinking_mode")
        val CHAT_TEMPLATE_OVERRIDE = stringPreferencesKey("chat_template_override")
        val FLASH_ATTENTION = booleanPreferencesKey("flash_attention")
        val ACTIVE_TTS_MODEL_ID = stringPreferencesKey("active_tts_model_id")
        val ACTIVE_STT_MODEL_ID = stringPreferencesKey("active_stt_model_id")
        val ACTIVE_VISION_MODEL_ID = stringPreferencesKey("active_vision_model_id")
        val DISABLE_RAM_GUARDRAIL = booleanPreferencesKey("disable_ram_guardrail")
        val EXECUTION_MEMORY_POLICY = stringPreferencesKey("execution_memory_policy")
        val TTS_AUTO_UNLOAD = booleanPreferencesKey("tts_auto_unload")
        val LOW_RAM_AUTO_FALLBACK = booleanPreferencesKey("low_ram_auto_fallback")
        val USE_SYSTEM_DEFAULT_TTS = booleanPreferencesKey("use_system_default_tts")
        val USE_SYSTEM_DEFAULT_STT = booleanPreferencesKey("use_system_default_stt")
        val AUTO_UPDATE_ENABLED = booleanPreferencesKey("auto_update_enabled")
        val LAST_UPDATE_CHECK_AT_MS = longPreferencesKey("last_update_check_at_ms")
        val NOTIFIED_UPDATE_VERSION_CODE = intPreferencesKey("notified_update_version_code")
        val NOTIFIED_UPDATE_TAG = stringPreferencesKey("notified_update_tag")
        val DISMISSED_UPDATE_VERSION_CODE = intPreferencesKey("dismissed_update_version_code")
        val UPDATE_HISTORY_JSON = stringPreferencesKey("update_history_json")
    }

    val settingsFlow: Flow<AppSettings> = context.localVaultPrefs.data
        .catch { emit(emptyPreferences()) }
        .map { p ->
            val rawSysPrompt = p[Keys.SYSTEM_PROMPT]
            val sysPrompt = if (rawSysPrompt.isNullOrBlank()) {
                InferenceConfig().systemPrompt
            } else {
                KeystoreManager.decrypt(rawSysPrompt).ifBlank { InferenceConfig().systemPrompt }
            }
            val themeMode = runCatching {
                ThemeMode.valueOf(p[Keys.THEME_MODE] ?: ThemeMode.DARK.name)
            }.getOrDefault(ThemeMode.DARK)

            val appearance = AppAppearanceConfig(
                themeMode = themeMode,
                accentPreset = runCatching {
                    AccentPreset.valueOf(p[Keys.ACCENT_PRESET] ?: AccentPreset.SIGNATURE.name)
                }.getOrDefault(AccentPreset.SIGNATURE),
                dynamicColor = p[Keys.DYNAMIC_COLOR] ?: false,
                fontScale = (p[Keys.FONT_SCALE] ?: 1.0f).coerceIn(0.85f, 1.30f),
                messageStyle = runCatching {
                    MessageStyle.valueOf(p[Keys.MESSAGE_STYLE] ?: MessageStyle.MODERN_BUBBLES.name)
                }.getOrDefault(MessageStyle.MODERN_BUBBLES),
                codeBlockTheme = runCatching {
                    CodeBlockTheme.valueOf(p[Keys.CODE_THEME] ?: CodeBlockTheme.OBSIDIAN.name)
                }.getOrDefault(CodeBlockTheme.OBSIDIAN),
                subtleChatTint = p[Keys.SUBTLE_CHAT_TINT] ?: false,
                graphicsMode = runCatching {
                    GraphicsMode.valueOf(p[Keys.GRAPHICS_MODE] ?: GraphicsMode.AUTO.name)
                }.getOrDefault(GraphicsMode.AUTO),
            )

            val pinnedSet = p[Keys.PINNED_SESSIONS]
                ?.split('|')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet()

            val drafts = buildMap<String, String> {
                p.asMap().forEach { (k, v) ->
                    if (k.name.startsWith(Keys.DRAFT_PREFIX) && v is String && v.isNotBlank()) {
                        val sid = k.name.removePrefix(Keys.DRAFT_PREFIX)
                        val dec = runCatching { KeystoreManager.decrypt(v) }.getOrNull()
                        if (!dec.isNullOrBlank()) put(sid, dec)
                    }
                }
            }

            AppSettings(
                onboardingDone = p[Keys.ONBOARDING_DONE] ?: false,
                lastSeenVersionCode = p[Keys.LAST_SEEN_VERSION] ?: 0,
                vaultLocked = p[Keys.VAULT_LOCKED] ?: false,
                proMode = p[Keys.PRO_MODE] ?: false,
                useVulkanGpu = p[Keys.USE_VULKAN_GPU] ?: false,
                powerMode = runCatching { PowerMode.valueOf(p[Keys.POWER_MODE] ?: "BALANCED") }.getOrDefault(PowerMode.BALANCED),
                themeMode = themeMode,
                appearance = appearance,
                hapticsEnabled = p[Keys.HAPTICS_ENABLED] ?: true,
                soundEnabled = p[Keys.SOUND_ENABLED] ?: false,
                soundVolume = (p[Keys.SOUND_VOLUME] ?: 0.65f).coerceIn(0f, 1f),
                pinnedSessionIds = pinnedSet,
                sessionDrafts = drafts,
                activeModelId = p[Keys.ACTIVE_MODEL_ID],
                activeTtsModelId = p[Keys.ACTIVE_TTS_MODEL_ID],
                activeSttModelId = p[Keys.ACTIVE_STT_MODEL_ID],
                activeVisionModelId = p[Keys.ACTIVE_VISION_MODEL_ID],
                disableRamGuardrail = p[Keys.DISABLE_RAM_GUARDRAIL] ?: false,
                executionMemoryPolicy = runCatching {
                    com.example.domain.model.ExecutionMemoryPolicy.valueOf(
                        p[Keys.EXECUTION_MEMORY_POLICY] ?: "MEMORY_SAVER",
                    )
                }.getOrDefault(com.example.domain.model.ExecutionMemoryPolicy.MEMORY_SAVER),
                ttsAutoUnload = p[Keys.TTS_AUTO_UNLOAD] ?: true,
                lowRamAutoFallback = p[Keys.LOW_RAM_AUTO_FALLBACK] ?: true,
                useSystemDefaultTts = p[Keys.USE_SYSTEM_DEFAULT_TTS] ?: false,
                useSystemDefaultStt = p[Keys.USE_SYSTEM_DEFAULT_STT] ?: false,
                encryptedHfToken = p[Keys.HF_TOKEN] ?: "",
                autoUpdateEnabled = p[Keys.AUTO_UPDATE_ENABLED] ?: true,
                lastUpdateCheckAtMs = p[Keys.LAST_UPDATE_CHECK_AT_MS] ?: 0L,
                notifiedUpdateVersionCode = p[Keys.NOTIFIED_UPDATE_VERSION_CODE] ?: 0,
                notifiedUpdateTag = p[Keys.NOTIFIED_UPDATE_TAG] ?: "",
                dismissedUpdateVersionCode = p[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0,
                updateHistoryJson = p[Keys.UPDATE_HISTORY_JSON] ?: "[]",
                inferenceConfig = InferenceConfig(
                    temperature = p[Keys.TEMPERATURE] ?: 0.7f,
                    topP = p[Keys.TOP_P] ?: 0.9f,
                    topK = p[Keys.TOP_K] ?: 40,
                    minP = p[Keys.MIN_P] ?: 0.05f,
                    repeatPenalty = p[Keys.REPEAT_PENALTY] ?: 1.1f,
                    maxTokens = p[Keys.MAX_TOKENS] ?: 512,
                    nCtx = p[Keys.N_CTX] ?: 2048,
                    nBatch = p[Keys.N_BATCH] ?: 256,
                    nThreads = p[Keys.N_THREADS] ?: 4,
                    nGpuLayers = p[Keys.N_GPU_LAYERS] ?: 0,
                    kvCacheType = runCatching { KvCacheType.valueOf(p[Keys.KV_TYPE] ?: "Q8_0") }.getOrDefault(KvCacheType.Q8_0),
                    systemPrompt = sysPrompt,
                    thinkingMode = p[Keys.THINKING_MODE] ?: false,
                    chatTemplateOverride = runCatching {
                        ChatTemplateFormat.valueOf(p[Keys.CHAT_TEMPLATE_OVERRIDE] ?: "AUTO")
                    }.getOrDefault(ChatTemplateFormat.AUTO),
                    flashAttention = p[Keys.FLASH_ATTENTION] ?: false,
                ),
            )
        }

    suspend fun setOnboardingDone(done: Boolean) {
        context.localVaultPrefs.edit { it[Keys.ONBOARDING_DONE] = done }
    }

    suspend fun setLastSeenVersionCode(versionCode: Int) {
        context.localVaultPrefs.edit { it[Keys.LAST_SEEN_VERSION] = versionCode }
    }

    suspend fun setVaultLocked(locked: Boolean) {
        context.localVaultPrefs.edit { it[Keys.VAULT_LOCKED] = locked }
    }

    suspend fun setProMode(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.PRO_MODE] = enabled }
    }

    suspend fun setUseVulkanGpu(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.USE_VULKAN_GPU] = enabled }
    }

    suspend fun setPowerMode(mode: PowerMode) {
        context.localVaultPrefs.edit { it[Keys.POWER_MODE] = mode.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.localVaultPrefs.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateAppearance(cfg: AppAppearanceConfig) {
        context.localVaultPrefs.edit {
            it[Keys.THEME_MODE] = cfg.themeMode.name
            it[Keys.ACCENT_PRESET] = cfg.accentPreset.name
            it[Keys.DYNAMIC_COLOR] = cfg.dynamicColor
            it[Keys.FONT_SCALE] = cfg.fontScale.coerceIn(0.85f, 1.30f)
            it[Keys.MESSAGE_STYLE] = cfg.messageStyle.name
            it[Keys.CODE_THEME] = cfg.codeBlockTheme.name
            it[Keys.SUBTLE_CHAT_TINT] = cfg.subtleChatTint
            it[Keys.GRAPHICS_MODE] = cfg.graphicsMode.name
        }
    }

    suspend fun setHapticsEnabled(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.HAPTICS_ENABLED] = enabled }
    }

    suspend fun setSoundSettings(enabled: Boolean, volume: Float) {
        context.localVaultPrefs.edit {
            it[Keys.SOUND_ENABLED] = enabled
            it[Keys.SOUND_VOLUME] = volume.coerceIn(0f, 1f)
        }
    }

    suspend fun setPinnedSessionIds(ids: Set<String>) {
        context.localVaultPrefs.edit {
            if (ids.isEmpty()) it.remove(Keys.PINNED_SESSIONS)
            else it[Keys.PINNED_SESSIONS] = ids.joinToString("|")
        }
    }

    suspend fun saveSessionDraft(sessionId: String, text: String) {
        val key = stringPreferencesKey("${Keys.DRAFT_PREFIX}$sessionId")
        context.localVaultPrefs.edit {
            if (text.isBlank()) it.remove(key)
            else it[key] = KeystoreManager.encrypt(text.take(4000))
        }
    }

    suspend fun setActiveModelId(id: String?) {
        context.localVaultPrefs.edit {
            if (id == null) it.remove(Keys.ACTIVE_MODEL_ID) else it[Keys.ACTIVE_MODEL_ID] = id
        }
    }

    suspend fun setActiveSlotModelId(slot: com.example.domain.model.ModelSlot, id: String?) {
        val key = when (slot) {
            com.example.domain.model.ModelSlot.CHAT_LLM -> Keys.ACTIVE_MODEL_ID
            com.example.domain.model.ModelSlot.VOICE_TTS -> Keys.ACTIVE_TTS_MODEL_ID
            com.example.domain.model.ModelSlot.SPEECH_STT -> Keys.ACTIVE_STT_MODEL_ID
            com.example.domain.model.ModelSlot.VISION -> Keys.ACTIVE_VISION_MODEL_ID
        }
        context.localVaultPrefs.edit {
            if (id == null) it.remove(key) else it[key] = id
        }
    }

    suspend fun setDisableRamGuardrail(disabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.DISABLE_RAM_GUARDRAIL] = disabled }
    }

    suspend fun setExecutionMemoryPolicy(policy: com.example.domain.model.ExecutionMemoryPolicy) {
        context.localVaultPrefs.edit { it[Keys.EXECUTION_MEMORY_POLICY] = policy.name }
    }

    suspend fun setTtsAutoUnload(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.TTS_AUTO_UNLOAD] = enabled }
    }

    suspend fun setLowRamAutoFallback(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.LOW_RAM_AUTO_FALLBACK] = enabled }
    }

    suspend fun setUseSystemDefaultTts(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.USE_SYSTEM_DEFAULT_TTS] = enabled }
    }

    suspend fun setUseSystemDefaultStt(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.USE_SYSTEM_DEFAULT_STT] = enabled }
    }

    suspend fun saveHfToken(plainToken: String) {
        context.localVaultPrefs.edit {
            if (plainToken.isBlank()) it.remove(Keys.HF_TOKEN)
            else it[Keys.HF_TOKEN] = KeystoreManager.encrypt(plainToken.trim())
        }
    }

    suspend fun setAutoUpdateEnabled(enabled: Boolean) {
        context.localVaultPrefs.edit { it[Keys.AUTO_UPDATE_ENABLED] = enabled }
    }

    suspend fun setLastUpdateCheckAtMs(timestampMs: Long) {
        context.localVaultPrefs.edit { it[Keys.LAST_UPDATE_CHECK_AT_MS] = timestampMs }
    }

    suspend fun markUpdateNotified(versionCode: Int, tag: String) {
        context.localVaultPrefs.edit {
            it[Keys.NOTIFIED_UPDATE_VERSION_CODE] = versionCode
            it[Keys.NOTIFIED_UPDATE_TAG] = tag
        }
    }

    suspend fun setDismissedUpdateVersionCode(versionCode: Int) {
        context.localVaultPrefs.edit { it[Keys.DISMISSED_UPDATE_VERSION_CODE] = versionCode }
    }

    suspend fun saveUpdateHistoryJson(json: String) {
        context.localVaultPrefs.edit { it[Keys.UPDATE_HISTORY_JSON] = json }
    }

    suspend fun updateInferenceConfig(cfg: InferenceConfig) {
        context.localVaultPrefs.edit {
            it[Keys.TEMPERATURE] = cfg.temperature
            it[Keys.TOP_P] = cfg.topP
            it[Keys.TOP_K] = cfg.topK
            it[Keys.MIN_P] = cfg.minP
            it[Keys.REPEAT_PENALTY] = cfg.repeatPenalty
            it[Keys.MAX_TOKENS] = cfg.maxTokens
            it[Keys.N_CTX] = cfg.nCtx
            it[Keys.N_BATCH] = cfg.nBatch
            it[Keys.N_THREADS] = cfg.nThreads
            it[Keys.N_GPU_LAYERS] = cfg.nGpuLayers
            it[Keys.KV_TYPE] = cfg.kvCacheType.name
            it[Keys.SYSTEM_PROMPT] = KeystoreManager.encrypt(cfg.systemPrompt)
            it[Keys.THINKING_MODE] = cfg.thinkingMode
            it[Keys.CHAT_TEMPLATE_OVERRIDE] = cfg.chatTemplateOverride.name
            it[Keys.FLASH_ATTENTION] = cfg.flashAttention
        }
    }

    suspend fun clearAll() {
        context.localVaultPrefs.edit { it.clear() }
    }
}
