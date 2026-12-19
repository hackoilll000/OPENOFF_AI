package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import com.example.core.security.KeystoreManager
import com.example.domain.model.InferenceConfig
import com.example.domain.model.KvCacheType
import com.example.domain.model.PowerMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.localVaultPrefs by preferencesDataStore(name = "localvault_settings")

data class AppSettings(
    val onboardingDone: Boolean = false,
    val vaultLocked: Boolean = false,
    val proMode: Boolean = false,
    val useVulkanGpu: Boolean = false,
    val powerMode: PowerMode = PowerMode.BALANCED,
    val activeModelId: String? = null,
    val encryptedHfToken: String = "",
    val inferenceConfig: InferenceConfig = InferenceConfig(),
) {
    val hfTokenPlain: String
        get() = if (encryptedHfToken.isBlank()) "" else KeystoreManager.decrypt(encryptedHfToken)
}

class SettingsPreferences(private val context: Context) {
    private object Keys {
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val VAULT_LOCKED = booleanPreferencesKey("vault_locked")
        val PRO_MODE = booleanPreferencesKey("pro_mode")
        val USE_VULKAN_GPU = booleanPreferencesKey("use_vulkan_gpu")
        val POWER_MODE = stringPreferencesKey("power_mode")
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
        AppSettings(
            onboardingDone = p[Keys.ONBOARDING_DONE] ?: false,
            vaultLocked = p[Keys.VAULT_LOCKED] ?: false,
            proMode = p[Keys.PRO_MODE] ?: false,
            useVulkanGpu = p[Keys.USE_VULKAN_GPU] ?: false,
            powerMode = runCatching { PowerMode.valueOf(p[Keys.POWER_MODE] ?: "BALANCED") }.getOrDefault(PowerMode.BALANCED),
            activeModelId = p[Keys.ACTIVE_MODEL_ID],
            encryptedHfToken = p[Keys.HF_TOKEN] ?: "",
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
            ),
        )
    }

    suspend fun setOnboardingDone(done: Boolean) {
        context.localVaultPrefs.edit { it[Keys.ONBOARDING_DONE] = done }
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

    suspend fun setActiveModelId(id: String?) {
        context.localVaultPrefs.edit {
            if (id == null) it.remove(Keys.ACTIVE_MODEL_ID) else it[Keys.ACTIVE_MODEL_ID] = id
        }
    }

    suspend fun saveHfToken(plainToken: String) {
        context.localVaultPrefs.edit {
            if (plainToken.isBlank()) it.remove(Keys.HF_TOKEN)
            else it[Keys.HF_TOKEN] = KeystoreManager.encrypt(plainToken.trim())
        }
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
        }
    }

    suspend fun clearAll() {
        context.localVaultPrefs.edit { it.clear() }
    }
}
