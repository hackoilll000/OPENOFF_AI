package com.example.data.hub

import com.example.domain.model.HardwareProfile

enum class ModelCategory(
    val label: String,
    val hubKey: String,
    val description: String,
) {
    DEFAULT("Default", "All", "Best optimized pick from every category for your phone"),
    LLM("LLM", "LLM", "Chat, Q&A, Hindi/English & reasoning"),
    CODE("Code", "Code", "Coding, debugging & automation scripts"),
    UNCENSORED("Uncensored", "Uncensored", "Open, unrestricted local assistants"),
    VISION("Vision", "Vision", "Image understanding & photo Q&A"),
    IMAGE("Image", "Image", "Offline text-to-image generation"),
    VIDEO("Video", "Video", "Offline text/image-to-video generation"),
    AUDIO("Audio", "Audio", "Offline speech-to-text (Whisper / ONNX)"),
    TTS("TTS", "TTS", "Offline natural text-to-speech voices"),
    EMBEDDINGS("Embeddings", "Embeddings", "RAG vector embeddings (BGE / MiniLM)"),
    TRANSLATION("Translate", "Translate", "Offline neural translation (Opus / NLLB)"),
    VISION_TOOLS("Vision AI", "VisionAI", "Depth, object detection & 4x upscaling");

    companion object {
        fun fromHubKey(key: String?): ModelCategory =
            entries.firstOrNull {
                it.hubKey.equals(key, ignoreCase = true) || it.label.equals(key, ignoreCase = true)
            } ?: DEFAULT
    }
}

data class RecommendedModelPreset(
    val title: String,
    val tagline: String,
    val minFreeRamMb: Long,
    val file: HubModelFile,
    val category: ModelCategory = ModelCategory.LLM,
    val speedRank: Int = 2, // 1 = ultra-fast, 2 = fast, 3 = balanced, 4 = heavier
    val isEasyOptimized: Boolean = false,
    val isDirectDownload: Boolean = true,
    val searchQuery: String = file.repoId,
)

data class CategoryPick(
    val category: ModelCategory,
    val preset: RecommendedModelPreset,
    val badgeLabel: String, // e.g. "Best Fit", "Fastest", "Easy Optimized"
)

data class CategoryRecommendations(
    val category: ModelCategory,
    val bestFit: RecommendedModelPreset,
    val fastest: RecommendedModelPreset,
    val easiest: RecommendedModelPreset,
    val items: List<RecommendedModelPreset>,
)

/**
 * Verified public Hugging Face starter models organized across every offline AI category
 * (`LLM`, `Code`, `Uncensored`, `Vision`, `Image`, `Video`, `Audio`, `TTS`).
 *
 * Automatically ranks and filters recommendations against the user's live RAM / DeviceTier
 * so both the Hub Default view and Studio Image/Video panels recommend models tailored to
 * each phone.
 */
object RecommendedModels {

    private fun preset(
        title: String,
        tagline: String,
        minFreeRamMb: Long,
        repoId: String,
        fileName: String,
        sizeBytes: Long,
        quantLabel: String,
        category: ModelCategory = ModelCategory.LLM,
        speedRank: Int = 2,
        isEasyOptimized: Boolean = false,
        isDirectDownload: Boolean = true,
        searchQuery: String = repoId,
    ) = RecommendedModelPreset(
        title = title,
        tagline = tagline,
        minFreeRamMb = minFreeRamMb,
        file = HubModelFile(
            repoId = repoId,
            path = fileName,
            fileName = fileName,
            sizeBytes = sizeBytes,
            sha256Oid = null,
            quantLabel = quantLabel,
            downloadUrl = "https://huggingface.co/$repoId/resolve/main/$fileName",
        ),
        category = category,
        speedRank = speedRank,
        isEasyOptimized = isEasyOptimized,
        isDirectDownload = isDirectDownload,
        searchQuery = searchQuery,
    )

    // Classic LLM starter presets (kept for backwards compatibility with pickForDevice)
    val catalog: List<RecommendedModelPreset> = listOf(
        preset(
            title = "SmolLM2 135M Instruct",
            tagline = "Ultra-tiny & fastest · Runs on almost any Android phone",
            minFreeRamMb = 250L,
            repoId = "bartowski/SmolLM2-135M-Instruct-GGUF",
            fileName = "SmolLM2-135M-Instruct-Q4_K_M.gguf",
            sizeBytes = 105_454_432L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.LLM,
            speedRank = 1,
            isEasyOptimized = true,
        ),
        preset(
            title = "SmolLM2 360M Instruct",
            tagline = "Tiny & snappy · Great for 3–4 GB RAM phones",
            minFreeRamMb = 550L,
            repoId = "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
            fileName = "smollm2-360m-instruct-q8_0.gguf",
            sizeBytes = 386_404_992L,
            quantLabel = "Q8_0",
            category = ModelCategory.LLM,
            speedRank = 1,
        ),
        preset(
            title = "Qwen2.5 0.5B Instruct",
            tagline = "Easiest multilingual chat (English + Hindi) · Low RAM",
            minFreeRamMb = 720L,
            repoId = "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491_400_032L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.LLM,
            speedRank = 2,
            isEasyOptimized = true,
        ),
        preset(
            title = "Llama 3.2 1B Instruct",
            tagline = "Balanced reasoning · Needs ~1.3 GB free RAM",
            minFreeRamMb = 1280L,
            repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeBytes = 807_694_464L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.LLM,
            speedRank = 2,
        ),
        preset(
            title = "SmolLM2 1.7B Instruct",
            tagline = "Capable offline assistant · Best for 6 GB+ RAM",
            minFreeRamMb = 1750L,
            repoId = "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
            fileName = "smollm2-1.7b-instruct-q4_k_m.gguf",
            sizeBytes = 1_055_609_536L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.LLM,
            speedRank = 3,
        ),
        preset(
            title = "Qwen2.5 1.5B Instruct",
            tagline = "Strong chat & Hindi/English · 6 GB+ RAM sweet spot",
            minFreeRamMb = 1850L,
            repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sizeBytes = 1_117_320_736L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.LLM,
            speedRank = 3,
            isEasyOptimized = true,
        ),
        preset(
            title = "Qwen2.5 3B Instruct",
            tagline = "High-quality offline chat · 8–12 GB+ RAM",
            minFreeRamMb = 3400L,
            repoId = "Qwen/Qwen2.5-3B-Instruct-GGUF",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            sizeBytes = 2_104_932_768L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.LLM,
            speedRank = 4,
        ),
    )

    val allCategoryPresets: List<RecommendedModelPreset> = catalog + listOf(
        // CODE
        preset(
            title = "Qwen2.5 Coder 0.5B",
            tagline = "Fastest offline coding helper for 4 GB phones",
            minFreeRamMb = 680L,
            repoId = "Qwen/Qwen2.5-Coder-0.5B-Instruct-GGUF",
            fileName = "qwen2.5-coder-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491_400_032L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.CODE,
            speedRank = 1,
            isEasyOptimized = true,
        ),
        preset(
            title = "Qwen2.5 Coder 1.5B",
            tagline = "Easy optimized coding & debugging · 6 GB+ RAM",
            minFreeRamMb = 1750L,
            repoId = "bartowski/Qwen2.5-Coder-1.5B-Instruct-GGUF",
            fileName = "Qwen2.5-Coder-1.5B-Instruct-Q4_K_M.gguf",
            sizeBytes = 1_117_320_736L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.CODE,
            speedRank = 2,
            isEasyOptimized = true,
        ),
        preset(
            title = "Qwen2.5 Coder 3B",
            tagline = "Best mobile coding accuracy · 8–12 GB+ RAM",
            minFreeRamMb = 3200L,
            repoId = "Qwen/Qwen2.5-Coder-3B-Instruct-GGUF",
            fileName = "qwen2.5-coder-3b-instruct-q4_k_m.gguf",
            sizeBytes = 2_104_932_768L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.CODE,
            speedRank = 3,
        ),

        // UNCENSORED
        preset(
            title = "TinyDolphin 2.8 (1.1B)",
            tagline = "Fastest lightweight uncensored chat for 4–6 GB phones",
            minFreeRamMb = 950L,
            repoId = "itlwas/TinyDolphin-2.8-1.1b-Q4_K_M-GGUF",
            fileName = "tinydolphin-2.8-1.1b.Q4_K_M.gguf",
            sizeBytes = 669_000_000L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.UNCENSORED,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "TinyDolphin 2.8 GGUF",
        ),
        preset(
            title = "Qwen2.5 1.5B Abliterated",
            tagline = "Balanced uncensored Qwen2.5 · Easy optimized for 6 GB+ RAM",
            minFreeRamMb = 1750L,
            repoId = "mlabonne/Qwen2.5-1.5B-Instruct-abliterated-GGUF",
            fileName = "qwen2.5-1.5b-instruct-abliterated-q4_k_m.gguf",
            sizeBytes = 1_117_000_000L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.UNCENSORED,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Qwen2.5 1.5B abliterated GGUF",
        ),
        preset(
            title = "Dolphin 3.0 Llama 3.1 8B",
            tagline = "Flagship uncensored reasoning · 12 GB+ RAM devices",
            minFreeRamMb = 6200L,
            repoId = "bartowski/Dolphin3.0-Llama3.1-8B-GGUF",
            fileName = "Dolphin3.0-Llama3.1-8B-Q4_K_M.gguf",
            sizeBytes = 4_920_000_000L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.UNCENSORED,
            speedRank = 4,
            isDirectDownload = false,
            searchQuery = "bartowski/Dolphin3.0-Llama3.1-8B-GGUF",
        ),

        // VISION
        preset(
            title = "SmolVLM 500M Instruct",
            tagline = "Fastest offline photo Q&A · Best mobile vision model",
            minFreeRamMb = 900L,
            repoId = "ggml-org/SmolVLM-500M-Instruct-GGUF",
            fileName = "SmolVLM-500M-Instruct-Q8_0.gguf",
            sizeBytes = 550_000_000L,
            quantLabel = "Q8_0",
            category = ModelCategory.VISION,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "ggml-org/SmolVLM-500M-Instruct-GGUF",
        ),
        preset(
            title = "Qwen2-VL 2B Instruct",
            tagline = "Sharper OCR & image chat · 8 GB+ RAM",
            minFreeRamMb = 2600L,
            repoId = "bartowski/Qwen2-VL-2B-Instruct-GGUF",
            fileName = "Qwen2-VL-2B-Instruct-Q4_K_M.gguf",
            sizeBytes = 1_650_000_000L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.VISION,
            speedRank = 3,
            isDirectDownload = false,
            searchQuery = "Qwen2-VL-2B-Instruct-GGUF",
        ),

        // IMAGE (OFFLINE DIFFUSION — clearly separated from Video)
        preset(
            title = "SD 1.5 Mobile (Q4_0 GGUF)",
            tagline = "Easy optimized offline image gen · 384–512px (4–6 GB RAM)",
            minFreeRamMb = 1600L,
            repoId = "second-state/stable-diffusion-v1-5-GGUF",
            fileName = "stable-diffusion-v1-5-pruned-emaonly-Q4_0.gguf",
            sizeBytes = 1_050_000_000L,
            quantLabel = "Q4_0",
            category = ModelCategory.IMAGE,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "stable-diffusion-v1-5 GGUF",
        ),
        preset(
            title = "SD-Turbo (Fast 1–4 Step)",
            tagline = "Fastest offline image generator · Great for quick previews",
            minFreeRamMb = 2200L,
            repoId = "second-state/stable-diffusion-turbo-GGUF",
            fileName = "sd-turbo-Q4_0.gguf",
            sizeBytes = 1_350_000_000L,
            quantLabel = "Q4_0",
            category = ModelCategory.IMAGE,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "sd-turbo gguf",
        ),
        preset(
            title = "SDXL-Turbo Quantized",
            tagline = "High-detail offline image gen · 10–12 GB+ RAM only",
            minFreeRamMb = 4500L,
            repoId = "second-state/stable-diffusion-xl-turbo-GGUF",
            fileName = "sdxl-turbo-Q4_0.gguf",
            sizeBytes = 3_400_000_000L,
            quantLabel = "Q4_0",
            category = ModelCategory.IMAGE,
            speedRank = 4,
            isDirectDownload = false,
            searchQuery = "sdxl turbo gguf",
        ),

        // VIDEO (OFFLINE VIDEO GEN — clearly separated from Image)
        preset(
            title = "LTX-Video (Quantized GGUF)",
            tagline = "Fastest open video gen GGUF · Tier 2/3 (8–12 GB+ RAM)",
            minFreeRamMb = 4200L,
            repoId = "city96/LTX-Video-gguf",
            fileName = "ltx-video-2b-v0.9.5-Q4_K_S.gguf",
            sizeBytes = 1_900_000_000L,
            quantLabel = "Q4_K_S",
            category = ModelCategory.VIDEO,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "city96/LTX-Video-gguf",
        ),
        preset(
            title = "Wan 2.1 T2V 1.3B GGUF",
            tagline = "Compact text-to-video · Easier on memory (8 GB+ RAM)",
            minFreeRamMb = 3600L,
            repoId = "city96/Wan2.1-T2V-1.3B-gguf",
            fileName = "wan2.1-t2v-1.3b-Q4_K_M.gguf",
            sizeBytes = 1_100_000_000L,
            quantLabel = "Q4_K_M",
            category = ModelCategory.VIDEO,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Wan2.1-T2V-1.3B gguf",
        ),
        preset(
            title = "Wan 2.1 T2V 14B GGUF",
            tagline = "Studio-grade offline video · Flagship 12 GB+ RAM only",
            minFreeRamMb = 8500L,
            repoId = "city96/Wan2.1-T2V-14B-gguf",
            fileName = "wan2.1-t2v-14b-Q3_K_S.gguf",
            sizeBytes = 6_400_000_000L,
            quantLabel = "Q3_K_S",
            category = ModelCategory.VIDEO,
            speedRank = 4,
            isDirectDownload = false,
            searchQuery = "city96/Wan2.1-T2V-14B-gguf",
        ),

        // AUDIO (OFFLINE STT / WHISPER / ONNX ASR)
        preset(
            title = "Whisper Tiny (ONNX ASR)",
            tagline = "Runs out-of-the-box via built-in ONNX Runtime · ~42 MB",
            minFreeRamMb = 140L,
            repoId = "onnx-community/whisper-tiny",
            fileName = "onnx/encoder_model_quantized.onnx",
            sizeBytes = 42_000_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.AUDIO,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "onnx-community/whisper-tiny",
        ),
        preset(
            title = "Whisper Tiny (GGML)",
            tagline = "Fastest native whisper.cpp voice-to-text · ~75 MB RAM",
            minFreeRamMb = 180L,
            repoId = "ggerganov/whisper.cpp",
            fileName = "ggml-tiny.bin",
            sizeBytes = 77_700_000L,
            quantLabel = "F16",
            category = ModelCategory.AUDIO,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "ggerganov/whisper.cpp",
        ),
        preset(
            title = "Whisper Base (Multilingual)",
            tagline = "Easy optimized Hindi + English transcription · ~148 MB",
            minFreeRamMb = 360L,
            repoId = "ggerganov/whisper.cpp",
            fileName = "ggml-base.bin",
            sizeBytes = 148_000_000L,
            quantLabel = "F16",
            category = ModelCategory.AUDIO,
            speedRank = 3,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "ggerganov/whisper.cpp",
        ),

        // TTS (OFFLINE VOICE)
        preset(
            title = "Piper Voices (ONNX)",
            tagline = "Fastest ultra-low-RAM offline speech · Great on 4 GB phones",
            minFreeRamMb = 120L,
            repoId = "rhasspy/piper-voices",
            fileName = "en/en_US/lessac/medium/en_US-lessac-medium.onnx",
            sizeBytes = 63_000_000L,
            quantLabel = "ONNX",
            category = ModelCategory.TTS,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "rhasspy/piper-voices",
        ),
        preset(
            title = "Kokoro 82M (ONNX)",
            tagline = "Best natural offline voice · Easy optimized for 6 GB+ RAM",
            minFreeRamMb = 450L,
            repoId = "onnx-community/Kokoro-82M-v1.0-ONNX",
            fileName = "onnx/model_quantized.onnx",
            sizeBytes = 92_000_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.TTS,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "onnx-community/Kokoro-82M-v1.0-ONNX",
        ),

        // EMBEDDINGS / RAG
        preset(
            title = "All-MiniLM-L6-v2 (ONNX)",
            tagline = "Ultra-fast local vector search & RAG embeddings · ~23 MB",
            minFreeRamMb = 120L,
            repoId = "Xenova/all-MiniLM-L6-v2",
            fileName = "onnx/model_quantized.onnx",
            sizeBytes = 23_500_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.EMBEDDINGS,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Xenova/all-MiniLM-L6-v2",
        ),
        preset(
            title = "BGE Small EN v1.5 (GGUF)",
            tagline = "High-recall semantic embeddings via llama.cpp embeddings=true",
            minFreeRamMb = 180L,
            repoId = "CompendiumLabs/bge-small-en-v1.5-gguf",
            fileName = "bge-small-en-v1.5-q8_0.gguf",
            sizeBytes = 36_000_000L,
            quantLabel = "Q8_0",
            category = ModelCategory.EMBEDDINGS,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "bge-small-en-v1.5 gguf",
        ),

        // TRANSLATION
        preset(
            title = "Opus-MT EN-HI (ONNX)",
            tagline = "Offline English ↔ Hindi neural translation · Low RAM",
            minFreeRamMb = 240L,
            repoId = "Xenova/opus-mt-en-hi",
            fileName = "onnx/encoder_model_quantized.onnx",
            sizeBytes = 78_000_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.TRANSLATION,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Xenova/opus-mt-en-hi",
        ),
        preset(
            title = "NLLB-200 600M (ONNX)",
            tagline = "200-language offline translation · Best on 6 GB+ RAM",
            minFreeRamMb = 950L,
            repoId = "Xenova/nllb-200-distilled-600M",
            fileName = "onnx/encoder_model_quantized.onnx",
            sizeBytes = 420_000_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.TRANSLATION,
            speedRank = 3,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Xenova/nllb-200-distilled-600M",
        ),

        // VISION UTILITIES (Detection, Depth, Upscaling)
        preset(
            title = "Depth Anything V2 Small (ONNX)",
            tagline = "Fast on-device monocular depth maps · ~26 MB",
            minFreeRamMb = 180L,
            repoId = "onnx-community/depth-anything-v2-small",
            fileName = "onnx/model_quantized.onnx",
            sizeBytes = 26_000_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.VISION_TOOLS,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "onnx-community/depth-anything-v2-small",
        ),
        preset(
            title = "YOLOv8n Live Detect (TFLite FP16)",
            tagline = "Verified live camera detector · XNNPACK · ~6 MB",
            minFreeRamMb = 120L,
            repoId = "SpotLab/YOLOv8Detection",
            fileName = "yolov8n_saved_model/yolov8n_float16.tflite",
            sizeBytes = 6_400_000L,
            quantLabel = "TFLITE-FP16",
            category = ModelCategory.VISION_TOOLS,
            speedRank = 1,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "SpotLab/YOLOv8Detection",
        ),
        preset(
            title = "YOLOv8n Live Detect (ONNX)",
            tagline = "Verified live camera detector · single-output [1,84,8400] · ~12 MB",
            minFreeRamMb = 160L,
            repoId = "Kalray/yolov8",
            fileName = "yolov8n.onnx",
            sizeBytes = 12_800_000L,
            quantLabel = "ONNX",
            category = ModelCategory.VISION_TOOLS,
            speedRank = 2,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Kalray/yolov8",
        ),
        preset(
            title = "Real-ESRGAN x4 (ONNX)",
            tagline = "4x super-resolution photo upscaling offline",
            minFreeRamMb = 350L,
            repoId = "Xenova/swin2SR-classical-sr-x2-64",
            fileName = "onnx/model_quantized.onnx",
            sizeBytes = 22_000_000L,
            quantLabel = "ONNX-Q8",
            category = ModelCategory.VISION_TOOLS,
            speedRank = 3,
            isEasyOptimized = true,
            isDirectDownload = false,
            searchQuery = "Xenova/swin2SR-classical-sr-x2-64",
        ),
    )

    /**
     * ONLY verified single-file object detection models compatible with LocalVault's
     * Live Camera Object Vision (`TfliteInferenceEngine` / `OnnxInferenceEngine` +
     * `ObjectDetectionDecoder`). Do NOT add VLMs, depth, upscale, or DETR/YOLOS models here.
     */
    val workingLiveDetectionPresets: List<RecommendedModelPreset> by lazy {
        allCategoryPresets.filter {
            it.category == ModelCategory.VISION_TOOLS &&
                it.file.repoId in setOf("SpotLab/YOLOv8Detection", "Kalray/yolov8")
        }
    }

    val incompatibleLiveVisionNames: List<String> = listOf(
        "SmolVLM / Qwen2-VL (.gguf photo Q&A only)",
        "Xenova/yolos-tiny (transformer multi-output, unsupported)",
        "Depth Anything / Swin2SR (depth & upscale, not detectors)",
    )

    val orderedCategories: List<ModelCategory> = listOf(
        ModelCategory.LLM,
        ModelCategory.CODE,
        ModelCategory.UNCENSORED,
        ModelCategory.VISION,
        ModelCategory.IMAGE,
        ModelCategory.VIDEO,
        ModelCategory.AUDIO,
        ModelCategory.TTS,
        ModelCategory.EMBEDDINGS,
        ModelCategory.TRANSLATION,
        ModelCategory.VISION_TOOLS,
    )

    /**
     * Picks up to 3 best-fit LLM starter presets for this device (used in Hub tests & quick start).
     */
    fun pickForDevice(profile: HardwareProfile): Pair<List<RecommendedModelPreset>, String> {
        val freeMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val fitting = catalog.filter { freeMb >= it.minFreeRamMb }
        val bestPreset = fitting.lastOrNull() ?: catalog.first()
        val picks = buildList {
            val smallest = catalog.first()
            if (bestPreset.file.fileName != smallest.file.fileName) {
                add(smallest)
            }
            add(bestPreset)
            val nextIdx = catalog.indexOf(bestPreset) + 1
            if (nextIdx in catalog.indices && size < 3) {
                add(catalog[nextIdx])
            }
        }
        return picks.distinctBy { it.file.fileName } to bestPreset.file.fileName
    }

    /**
     * Returns the single best device-optimized model recommendation from EVERY category
     * (`LLM`, `Code`, `Uncensored`, `Vision`, `Image`, `Video`, `Audio`, `TTS`) for the
     * Hub "Default" showcase view.
     */
    fun pickDefaultShowcase(profile: HardwareProfile): List<CategoryPick> =
        orderedCategories.map { cat ->
            val rec = pickForCategory(cat, profile)
            val freeMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L)
            val badge = if (freeMb >= rec.bestFit.minFreeRamMb) "Best Fit" else "Smallest"
            CategoryPick(category = cat, preset = rec.bestFit, badgeLabel = badge)
        }

    /**
     * Ranks models within a single [ModelCategory] for the user's device, identifying
     * `bestFit`, `fastest`, and `easiest` (easy-optimized) picks.
     */
    fun pickForCategory(category: ModelCategory, profile: HardwareProfile): CategoryRecommendations {
        val pool = if (category == ModelCategory.DEFAULT) catalog else {
            allCategoryPresets.filter { it.category == category }.ifEmpty { catalog }
        }
        val freeMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val fitting = pool.filter { freeMb >= it.minFreeRamMb }
        val bestFit = fitting.maxByOrNull { it.minFreeRamMb } ?: pool.minByOrNull { it.minFreeRamMb } ?: pool.first()
        val fastest = pool.minWithOrNull(compareBy({ it.speedRank }, { it.minFreeRamMb })) ?: pool.first()
        val easiest = (fitting.filter { it.isEasyOptimized }.maxByOrNull { it.minFreeRamMb })
            ?: pool.firstOrNull { it.isEasyOptimized }
            ?: bestFit

        val ordered = buildList {
            add(bestFit)
            add(fastest)
            add(easiest)
            addAll(pool)
        }.distinctBy { it.file.repoId + "::" + it.file.fileName }

        return CategoryRecommendations(
            category = category,
            bestFit = bestFit,
            fastest = fastest,
            easiest = easiest,
            items = ordered,
        )
    }

    fun badgeForPreset(
        preset: RecommendedModelPreset,
        rec: CategoryRecommendations,
    ): List<String> = buildList {
        if (preset.file.fileName == rec.bestFit.file.fileName && preset.file.repoId == rec.bestFit.file.repoId) add("Best Fit")
        if (preset.file.fileName == rec.fastest.file.fileName && preset.file.repoId == rec.fastest.file.repoId) add("Fastest")
        if (preset.file.fileName == rec.easiest.file.fileName && preset.file.repoId == rec.easiest.file.repoId) add("Easy")
    }.ifEmpty { listOf(preset.file.quantLabel) }

    /**
     * Picks the best real downloadable file inside a Hugging Face repo tree for a
     * [RecommendedModelPreset] so tapping Download always starts an in-app download
     * instead of opening a browser or hitting a 404 on a slightly renamed quant file.
     */
    fun selectBestFileForPreset(
        files: List<HubModelFile>,
        preset: RecommendedModelPreset,
    ): HubModelFile? {
        if (files.isEmpty()) return null
        val targetName = preset.file.fileName.substringAfterLast('/')
        val exactMatch = files.firstOrNull {
            it.fileName.equals(targetName, ignoreCase = true) ||
                it.path.equals(preset.file.path, ignoreCase = true)
        }
        if (exactMatch != null) return exactMatch

        val nonProjectors = files.filterNot {
            it.fileName.contains("mmproj", ignoreCase = true)
        }.ifEmpty { files }

        val nonSplit = nonProjectors.filterNot {
            GgufHeaderParser.isSplitGgufFileName(it.fileName)
        }.ifEmpty { nonProjectors }

        val preferredExt = targetName.substringAfterLast('.', "").lowercase()
        val extMatches = if (preferredExt.isNotBlank()) {
            nonSplit.filter { it.fileName.lowercase().endsWith(".$preferredExt") }
        } else {
            emptyList()
        }
        val pool = extMatches.ifEmpty { nonSplit }
        val targetQuant = preset.file.quantLabel.uppercase()
        val targetSize = preset.file.sizeBytes

        return pool.minByOrNull { candidate ->
            val nameUpper = candidate.fileName.uppercase()
            val quantUpper = candidate.quantLabel.uppercase()
            val quantPenalty = when {
                targetQuant.isNotBlank() && (quantUpper == targetQuant || targetQuant in nameUpper) -> 0
                "Q4_K_M" in nameUpper -> 1
                "Q4_0" in nameUpper -> 2
                "Q4_K_S" in nameUpper -> 3
                "IQ4_XS" in nameUpper -> 4
                "Q5_K_M" in nameUpper -> 5
                "Q8_0" in nameUpper -> 6
                "Q3_K" in nameUpper -> 7
                else -> 10
            }
            val sizeDelta = if (targetSize > 0L && candidate.sizeBytes > 0L) {
                kotlin.math.abs(candidate.sizeBytes - targetSize)
            } else {
                candidate.sizeBytes.takeIf { it > 0L } ?: Long.MAX_VALUE / 4L
            }
            quantPenalty * 100_000_000_000L + (sizeDelta / 1024L)
        }
    }
}

