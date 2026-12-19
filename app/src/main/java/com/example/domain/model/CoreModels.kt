package com.example.domain.model

enum class DeviceTier(val code: Int, val label: String, val ramRange: String, val recommendedParams: String) {
    TIER_0_ULTRA_LOW(0, "Tier 0", "<= 4 GB RAM", "0.5B–1.5B (Q4_K_M / IQ3_XS)"),
    TIER_1_BUDGET_MID(1, "Tier 1", "5–6 GB RAM", "1.5B–4B (Q4_K_M / IQ4_XS)"),
    TIER_2_UPPER_MID(2, "Tier 2", "7–9 GB RAM", "4B–8B (IQ3_M / Q4_K_M)"),
    TIER_3_FLAGSHIP(3, "Tier 3", "10+ GB RAM", "8B–14B (Q4_K_M / Q5_K_M)"),
}

enum class CompatibilityBadge(val label: String) {
    OPTIMAL("OPTIMAL"),
    USABLE_SLOWER("USABLE"),
    HIGH_RAM_RISK("HIGH RISK"),
    UNSUPPORTED("UNSUPPORTED"),
}

enum class KvCacheType(val ordinalCode: Int, val label: String, val bytesPerElement: Double) {
    F16(0, "F16", 2.0),
    Q8_0(1, "Q8_0", 1.0625),
    Q4_0(2, "Q4_0", 0.5625),
}

enum class PowerMode(val label: String, val threadFactor: Float, val batchCap: Int) {
    BATTERY_SAVER("Battery Saver", 0.5f, 128),
    BALANCED("Balanced", 1.0f, 256),
    TURBO("Turbo", 1.0f, 512),
}

enum class ThermalLevel(val label: String) {
    NOMINAL("Cool"),
    MODERATE("Warm"),
    SEVERE("Throttling"),
    CRITICAL("Paused"),
}

data class HardwareProfile(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val swapTotalBytes: Long,
    val freeStorageBytes: Long,
    val totalStorageBytes: Long,
    val logicalCores: Int,
    val perfCores: Int,
    val effCores: Int,
    val primaryAbi: String,
    val hasDotProd: Boolean,
    val hasFp16: Boolean,
    val hasI8mm: Boolean,
    val hasBf16: Boolean,
    val hasSve: Boolean,
    val hasVulkan: Boolean,
    val vulkanVersion: String,
    val thermalLevel: ThermalLevel,
    val tier: DeviceTier,
    val osSafetyReserveBytes: Long,
    val usableBudgetBytes: Long,
) {
    val totalRamGb: Double get() = totalRamBytes / BYTES_PER_GB
    val availableRamGb: Double get() = availableRamBytes / BYTES_PER_GB
    val usableBudgetGb: Double get() = usableBudgetBytes / BYTES_PER_GB
    val freeStorageGb: Double get() = freeStorageBytes / BYTES_PER_GB
    val usedRamRatio: Float get() = if (totalRamBytes > 0L) {
        ((totalRamBytes - availableRamBytes).toFloat() / totalRamBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f

    companion object {
        const val BYTES_PER_GB = 1024.0 * 1024.0 * 1024.0
        const val BYTES_PER_MB = 1024.0 * 1024.0
    }
}

data class ModelArchEstimate(
    val nLayers: Int = 28,
    val nKvHeads: Int = 4,
    val headDim: Int = 128,
    val defaultCtx: Int = 4096,
)

data class RamGuardrailDecision(
    val badge: CompatibilityBadge,
    val canLoad: Boolean,
    val requiredRamBytes: Long,
    val kvCacheBytes: Long,
    val scratchBufferBytes: Long,
    val adjustedCtx: Int,
    val adjustedKvType: KvCacheType,
    val disableGpuOffload: Boolean,
    val autoAdjusted: Boolean,
    val explanation: String,
    val recommendedAlternative: String?,
)

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Gunmetal"),
    AMOLED("AMOLED"),
}

enum class GraphicsMode(val label: String) {
    AUTO("Auto"),
    SMOOTH("Smooth"),
    BATTERY_LITE("Battery"),
}

enum class AccentPreset(val label: String) {
    SIGNATURE("Signature"),
    OBSIDIAN_GOLD("Obsidian Gold"),
    ROSE_QUARTZ("Rose Quartz"),
    DEEP_EMERALD("Deep Emerald"),
    MONOCHROME("Monochrome"),
    ELECTRIC_SLATE("Electric Slate"),
}

enum class MessageStyle(val label: String) {
    MODERN_BUBBLES("Bubbles"),
    MINIMAL_FLAT("Minimal Flat"),
    COMPACT_TERMINAL("Terminal"),
}

enum class CodeBlockTheme(val label: String) {
    OBSIDIAN("Obsidian"),
    HIGH_CONTRAST("Contrast"),
    WARM_SEPIA("Warm Cream"),
}

data class AppAppearanceConfig(
    val themeMode: ThemeMode = ThemeMode.DARK, // Signature default: Gunmetal Cream
    val accentPreset: AccentPreset = AccentPreset.SIGNATURE,
    val dynamicColor: Boolean = false,
    val fontScale: Float = 1.0f,
    val messageStyle: MessageStyle = MessageStyle.MODERN_BUBBLES,
    val codeBlockTheme: CodeBlockTheme = CodeBlockTheme.OBSIDIAN,
    val subtleChatTint: Boolean = false,
    val graphicsMode: GraphicsMode = GraphicsMode.AUTO,
)

enum class ChatTemplateFormat(val label: String, val key: String) {
    AUTO("Auto (GGUF)", "auto"),
    CHATML("ChatML", "chatml"),
    LLAMA3("Llama-3", "llama3"),
    GEMMA("Gemma", "gemma"),
    PHI("Phi", "phi"),
    MISTRAL("Mistral", "mistral"),
}

enum class EnginePreference(val label: String, val shortLabel: String, val key: String) {
    AUTO("Auto (Smart Route)", "Auto", "auto"),
    LATEST("Latest Engine", "Latest", "latest"),
    LEGACY("Legacy Engine", "Legacy", "legacy");

    companion object {
        fun fromKey(key: String?): EnginePreference =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true) }
                ?: AUTO
    }
}

enum class ResolvedEngine(val label: String, val shortLabel: String) {
    LATEST("Latest (libllama_latest.so)", "Latest"),
    LEGACY("Legacy (libllama_legacy.so)", "Legacy"),
    BUNDLED_LEGACY("Bundled (llama.cpp 0.5.3)", "Bundled"),
}

data class EngineRouteDecision(
    val preferred: ResolvedEngine,
    val fallback: ResolvedEngine?,
    val reason: String,
    val targetMissingInBuild: Boolean = false,
)

enum class GgufModelRole(val key: String, val badgeLabel: String, val isStandaloneChatRunnable: Boolean) {
    TEXT_LLM("TEXT_LLM", "LLM", true),
    MOE_LLM("MOE_LLM", "MoE LLM", true),
    VISION_LANGUAGE_MODEL("VISION_LANGUAGE_MODEL", "Vision VLM", true),
    VISION_PROJECTOR("VISION_PROJECTOR", "mmproj", false),
    EMBEDDING("EMBEDDING", "Embedding", false),
    AUDIO_TTS("AUDIO_TTS", "Audio/TTS", false),
    SPLIT_SHARD("SPLIT_SHARD", "Split File", false),
    CORRUPTED_OR_INCOMPLETE("CORRUPTED_OR_INCOMPLETE", "Invalid", false);

    companion object {
        fun fromKey(key: String?): GgufModelRole =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true) }
                ?: TEXT_LLM
    }
}

data class GgufHeaderSummary(
    val version: Int,
    val tensorCount: Long,
    val kvCount: Long,
    val architecture: String,
    val fileTypeLabel: String,
    val quantizationVersion: Int = 0,
    val generalType: String = "",
    val expertCount: Int = 0,
    val poolingType: Int = -1,
    val hasVisionEncoder: Boolean = false,
    val hasAudioEncoder: Boolean = false,
    val fileName: String = "",
)

data class GgufMetadata(
    val version: Int,
    val tensorCount: Long,
    val kvCount: Long,
    val architecture: String,
    val modelName: String,
    val fileTypeLabel: String,
    val contextLength: Int,
    val blockCount: Int,
    val kvHeadCount: Int,
    val embeddingLength: Int,
    val headCount: Int,
    val chatTemplate: String,
    val eosTokenId: Int = -1,
    val eosTokenString: String = "",
    val bosTokenString: String = "",
    val stopSequences: List<String> = emptyList(),
    val quantizationVersion: Int = 0,
    val rawTemplateSnippet: String = "",
    val generalType: String = "",
    val expertCount: Int = 0,
    val poolingType: Int = -1,
    val hasVisionEncoder: Boolean = false,
    val hasAudioEncoder: Boolean = false,
    val projectorType: String = "",
)

data class InferenceConfig(
    val temperature: Float = 0.7f,
    val topP: Float = 0.9f,
    val topK: Int = 40,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
    val maxTokens: Int = 512,
    val nCtx: Int = 2048,
    val nBatch: Int = 256,
    val nThreads: Int = 4,
    val nGpuLayers: Int = 0,
    val kvCacheType: KvCacheType = KvCacheType.Q8_0,
    val systemPrompt: String = "You are a helpful, concise offline AI assistant inside LocalVault, an Android app built by Ayush Mondal (age 14, YouTuber: TRB FireOps) on December 19, 2026. Format replies cleanly using Markdown headings, bold key terms, bullet lists, and code blocks when helpful.",
    val thinkingMode: Boolean = false,
    val chatTemplateOverride: ChatTemplateFormat = ChatTemplateFormat.AUTO,
    val flashAttention: Boolean = false,
)

data class WatchdogQuarantine(
    val modelId: String,
    val modelName: String,
    val failedAtEpochMs: Long,
    val reason: String,
)
