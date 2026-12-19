package com.example.data.hub

import com.example.domain.model.HardwareProfile

data class RecommendedModelPreset(
    val title: String,
    val tagline: String,
    val minFreeRamMb: Long,
    val file: HubModelFile,
)

/**
 * Live-verified, public, non-gated Hugging Face GGUF starter models sorted smallest-first.
 * Automatically matched against the user's live free & total RAM so even 4 GB devices get a
 * fast, crash-free one-tap offline model recommendation right at the top of the Hub.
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
    )

    val catalog: List<RecommendedModelPreset> = listOf(
        preset(
            title = "SmolLM2 135M Instruct",
            tagline = "Ultra-tiny · Runs on almost any Android phone",
            minFreeRamMb = 250L,
            repoId = "bartowski/SmolLM2-135M-Instruct-GGUF",
            fileName = "SmolLM2-135M-Instruct-Q4_K_M.gguf",
            sizeBytes = 105_454_432L,
            quantLabel = "Q4_K_M",
        ),
        preset(
            title = "SmolLM2 360M Instruct",
            tagline = "Tiny & fast · Great for 3–4 GB RAM phones",
            minFreeRamMb = 550L,
            repoId = "HuggingFaceTB/SmolLM2-360M-Instruct-GGUF",
            fileName = "smollm2-360m-instruct-q8_0.gguf",
            sizeBytes = 386_404_992L,
            quantLabel = "Q8_0",
        ),
        preset(
            title = "Qwen2.5 0.5B Instruct",
            tagline = "Best small multilingual chat (English + Hindi)",
            minFreeRamMb = 720L,
            repoId = "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491_400_032L,
            quantLabel = "Q4_K_M",
        ),
        preset(
            title = "Llama 3.2 1B Instruct",
            tagline = "Balanced reasoning · Needs ~1.3 GB free RAM",
            minFreeRamMb = 1280L,
            repoId = "bartowski/Llama-3.2-1B-Instruct-GGUF",
            fileName = "Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            sizeBytes = 807_694_464L,
            quantLabel = "Q4_K_M",
        ),
        preset(
            title = "SmolLM2 1.7B Instruct",
            tagline = "Capable offline assistant · Best for 6 GB+ RAM",
            minFreeRamMb = 1750L,
            repoId = "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
            fileName = "smollm2-1.7b-instruct-q4_k_m.gguf",
            sizeBytes = 1_055_609_536L,
            quantLabel = "Q4_K_M",
        ),
        preset(
            title = "Qwen2.5 1.5B Instruct",
            tagline = "Strong coding & Hindi/English · 6 GB+ RAM",
            minFreeRamMb = 1850L,
            repoId = "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
            fileName = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sizeBytes = 1_117_320_736L,
            quantLabel = "Q4_K_M",
        ),
        preset(
            title = "Qwen2.5 3B Instruct",
            tagline = "High quality offline chat · 8–12 GB+ RAM",
            minFreeRamMb = 3400L,
            repoId = "Qwen/Qwen2.5-3B-Instruct-GGUF",
            fileName = "qwen2.5-3b-instruct-q4_k_m.gguf",
            sizeBytes = 2_104_932_768L,
            quantLabel = "Q4_K_M",
        ),
    )

    /**
     * Picks up to 3 best-fit starter presets for this device:
     * 1) Always includes the smallest ultra-safe fallback (`SmolLM2 135M`).
     * 2) Picks the smartest model that comfortably fits current free RAM (marked as Best Fit).
     * 3) Shows the next step up if available.
     */
    fun pickForDevice(profile: HardwareProfile): Pair<List<RecommendedModelPreset>, String> {
        val freeMb = (profile.availableRamBytes / (1024L * 1024L)).coerceAtLeast(0L)
        val fitting = catalog.filter { freeMb >= it.minFreeRamMb }
        val bestPreset = fitting.lastOrNull() ?: catalog.first()
        val picks = buildList {
            // Always show the safest ultra-tiny option first when device is tight on RAM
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
}
