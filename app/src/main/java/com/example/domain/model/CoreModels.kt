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
    val usedMmap: Boolean = false,
    val mmapResidentBytes: Long = requiredRamBytes,
    val effectiveZramCreditBytes: Long = 0L,
    val bypassedByPolicy: Boolean = false,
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
    BATTERY_LITE("Fast"),
    OPTIMIZE("Optimize"),
}

enum class AccentPreset(val label: String) {
    SIGNATURE("Signature"),
    OBSIDIAN_GOLD("Obsidian Gold"),
    ROSE_QUARTZ("Rose Quartz"),
    DEEP_EMERALD("Deep Emerald"),
    MONOCHROME("Monochrome"),
    ELECTRIC_SLATE("Electric Slate"),
    NORDIC_ICE("Nordic Ice"),
    AMBER_SAND("Amber Sand"),
    CYBER_MINT("Cyber Mint"),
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
    IMAGE_DIFFUSION("IMAGE_DIFFUSION", "Image Gen", false),
    SPLIT_SHARD("SPLIT_SHARD", "Split File", false),
    CORRUPTED_OR_INCOMPLETE("CORRUPTED_OR_INCOMPLETE", "Invalid", false);

    companion object {
        fun fromKey(key: String?): GgufModelRole =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) || it.name.equals(key, ignoreCase = true) }
                ?: TEXT_LLM
    }
}

enum class ModelFormat(val label: String, val extension: String) {
    GGUF("GGUF", "gguf"),
    ONNX("ONNX", "onnx"),
    TFLITE("TFLite", "tflite"),
    NCNN("NCNN", "param"),
    BIN_GGML("GGML .bin", "bin"),
    SAFETENSORS("Safetensors", "safetensors"),
    UNKNOWN("Binary", "");

    companion object {
        fun fromKey(key: String?): ModelFormat =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) || it.label.equals(key, ignoreCase = true) }
                ?: UNKNOWN
    }
}

enum class EngineType(val label: String, val shortLabel: String) {
    LLAMA_CPP("llama.cpp (mmap)", "llama.cpp"),
    ONNX_RUNTIME("ONNX Runtime", "ONNX RT"),
    TFLITE("TensorFlow Lite / LiteRT", "TFLite"),
    NCNN("NCNN Mobile", "NCNN"),
    WHISPER_CPP("whisper.cpp", "whisper.cpp"),
    STABLE_DIFFUSION_CPP("stable-diffusion.cpp", "SD.cpp"),
    SYSTEM_FALLBACK("Android System Engine", "System");

    companion object {
        fun fromKey(key: String?): EngineType =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) || it.shortLabel.equals(key, ignoreCase = true) }
                ?: LLAMA_CPP
    }
}

enum class ModalityKind {
    TEXT,
    IMAGE,
    AUDIO,
    FLOAT_ARRAY,
    BOUNDING_BOXES,
    MULTIMODAL,
}

/**
 * Canonical 12 offline multi-modal AI categories supported across Vault, Hub,
 * EngineRouter, and PipelineManager.
 */
enum class ModelCategory(
    val badgeLabel: String,
    val displayName: String,
    val recommendedRuntime: EngineType,
    val expectedInput: ModalityKind,
    val outputModality: ModalityKind,
    val isLightweight: Boolean = false,
) {
    TEXT_GENERATION("LLM", "Text Generation (Chat / LLM)", EngineType.LLAMA_CPP, ModalityKind.TEXT, ModalityKind.TEXT),
    SUMMARIZATION("SUMMARY", "Summarization", EngineType.LLAMA_CPP, ModalityKind.TEXT, ModalityKind.TEXT),
    TRANSLATION("TRANSLATE", "Translation", EngineType.ONNX_RUNTIME, ModalityKind.TEXT, ModalityKind.TEXT, isLightweight = true),
    TEXT_EMBEDDINGS("EMBED", "Text Embeddings / RAG", EngineType.LLAMA_CPP, ModalityKind.TEXT, ModalityKind.FLOAT_ARRAY, isLightweight = true),
    IMAGE_GENERATION("IMAGE-GEN", "Image Generation (Text-to-Image)", EngineType.STABLE_DIFFUSION_CPP, ModalityKind.TEXT, ModalityKind.IMAGE),
    IMAGE_UPSCALING("UPSCALE", "Image-to-Image / Upscaling", EngineType.ONNX_RUNTIME, ModalityKind.IMAGE, ModalityKind.IMAGE, isLightweight = true),
    VISION_VLM("VLM", "Image-to-Text (Vision / VLM)", EngineType.LLAMA_CPP, ModalityKind.IMAGE, ModalityKind.TEXT),
    IMAGE_DETECTION("DETECT", "Classification & Object Detection", EngineType.TFLITE, ModalityKind.IMAGE, ModalityKind.BOUNDING_BOXES, isLightweight = true),
    DEPTH_ESTIMATION("DEPTH", "Depth Estimation", EngineType.ONNX_RUNTIME, ModalityKind.IMAGE, ModalityKind.FLOAT_ARRAY, isLightweight = true),
    SPEECH_TO_TEXT("ASR", "Speech-to-Text (ASR)", EngineType.WHISPER_CPP, ModalityKind.AUDIO, ModalityKind.TEXT),
    TEXT_TO_SPEECH("TTS", "Text-to-Speech & Voice Clone", EngineType.ONNX_RUNTIME, ModalityKind.TEXT, ModalityKind.AUDIO, isLightweight = true),
    TEXT_TO_AUDIO_MUSIC("MUSIC", "Text-to-Audio / Music Gen", EngineType.ONNX_RUNTIME, ModalityKind.TEXT, ModalityKind.AUDIO);

    companion object {
        fun fromKey(key: String?): ModelCategory =
            entries.firstOrNull {
                it.name.equals(key, ignoreCase = true) || it.badgeLabel.equals(key, ignoreCase = true)
            } ?: TEXT_GENERATION
    }
}

enum class ExecutionMemoryPolicy(val label: String, val description: String) {
    MEMORY_SAVER(
        label = "Memory-Saver",
        description = "Auto-unloads each model after its step completes before loading the next via mmap (Best for 6 GB RAM).",
    ),
    KEEP_WARM(
        label = "Keep-Warm",
        description = "Keeps lightweight engines (TTS/Embeddings/Detection) resident in RAM for instant chaining.",
    ),
}

enum class ModelSlot(
    val label: String,
    val shortLabel: String,
    val engineName: String,
) {
    CHAT_LLM("Chat Model", "Chat", "llama.cpp"),
    VOICE_TTS("Voice (TTS)", "TTS", "ONNX Runtime / System"),
    SPEECH_STT("Speech (STT)", "STT", "whisper.cpp / System"),
    VISION("Vision / Multimodal", "Vision", "CLIP / mmproj / SD"),
}

enum class EngineResidencyState(val label: String) {
    UNASSIGNED("Unassigned"),
    IDLE_LAZY("Lazy (Disk)"),
    LOADING("Loading…"),
    ACTIVE_IN_RAM("Active (RAM)"),
    UNLOADED_LOW_RAM("Low-RAM Fallback"),
    ERROR("Route Notice"),
}

data class SlotRuntimeState(
    val slot: ModelSlot,
    val assignedModelId: String? = null,
    val assignedModelName: String = "Not assigned",
    val engineLabel: String = slot.engineName,
    val residency: EngineResidencyState = EngineResidencyState.UNASSIGNED,
    val estimatedRamBytes: Long = 0L,
    val statusDetail: String = "",
)

data class MultiModelSlotSnapshot(
    val chatSlot: SlotRuntimeState = SlotRuntimeState(ModelSlot.CHAT_LLM),
    val ttsSlot: SlotRuntimeState = SlotRuntimeState(ModelSlot.VOICE_TTS),
    val sttSlot: SlotRuntimeState = SlotRuntimeState(ModelSlot.SPEECH_STT),
    val visionSlot: SlotRuntimeState = SlotRuntimeState(ModelSlot.VISION),
    val totalActiveAiRamBytes: Long = 0L,
    val safeConcurrentHeadroomBytes: Long = 0L,
    val lastRoutingNotice: String? = null,
) {
    val allSlots: List<SlotRuntimeState>
        get() = listOf(chatSlot, ttsSlot, sttSlot, visionSlot)

    fun slotState(slot: ModelSlot): SlotRuntimeState = when (slot) {
        ModelSlot.CHAT_LLM -> chatSlot
        ModelSlot.VOICE_TTS -> ttsSlot
        ModelSlot.SPEECH_STT -> sttSlot
        ModelSlot.VISION -> visionSlot
    }
}

enum class SecondaryLoadAction {
    ALLOW_CONCURRENT,
    UNLOAD_OTHER_SECONDARY_THEN_LOAD,
    USE_LOW_RAM_FALLBACK,
}

data class MultiModelMemoryDecision(
    val action: SecondaryLoadAction,
    val reason: String,
    val slotsToUnloadFirst: List<ModelSlot> = emptyList(),
    val projectedTotalRamBytes: Long = 0L,
    val remainingHeadroomBytes: Long = 0L,
)

data class ModelSlotRouteResult(
    val targetSlot: ModelSlot,
    val targetEngineLabel: String,
    val autoRerouted: Boolean,
    val canKeepChatLlmActive: Boolean,
    val diagnosticTitle: String,
    val diagnosticMessage: String,
    val recommendedAction: String? = null,
    val isCompatibleWithAssignedEngine: Boolean = true,
)

data class ParsedModelDescriptor(
    val category: ModelCategory,
    val format: ModelFormat,
    val engineType: EngineType,
    val role: GgufModelRole,
    val architecture: String,
    val quantLabel: String,
    val contextLength: Int = 4096,
    val blockCount: Int = 24,
    val kvHeadCount: Int = 4,
    val headCount: Int = 24,
    val embeddingLength: Int = 2048,
    val chatTemplate: String = "N/A",
    val isEmbedding: Boolean = false,
    val isVisionProjector: Boolean = false,
    val diagnosticSummary: String = "",
    val ggufMetadata: GgufMetadata? = null,
)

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
