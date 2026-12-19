package com.example.data.hub

import com.example.data.local.InstalledModelEntity
import com.example.domain.model.GgufModelRole

/**
 * Pure-Kotlin helper that automatically pairs downloaded/imported `mmproj-*.gguf`
 * vision projectors with their matching base VLM models (`Qwen2-VL`, `SmolVLM`,
 * `LFM3-VL`, `LLaVA`, etc.) and filters standalone projectors out of the main
 * Play/Load list so users never accidentally pass a projector to `llama_model_load_from_file`.
 */
object ModelRegistryPairing {

    fun isProjector(model: InstalledModelEntity): Boolean {
        if (GgufModelRole.fromKey(model.modelRole) == GgufModelRole.VISION_PROJECTOR) return true
        val lower = "${model.fileName} ${model.architecture}".lowercase()
        return lower.contains("mmproj") || model.architecture.equals("clip", ignoreCase = true)
    }

    fun isVlmCandidate(model: InstalledModelEntity): Boolean {
        val role = GgufModelRole.fromKey(model.modelRole)
        if (role == GgufModelRole.VISION_LANGUAGE_MODEL) return true
        if (isProjector(model) || role == GgufModelRole.EMBEDDING || role == GgufModelRole.AUDIO_TTS) return false
        val lower = "${model.repoId} ${model.fileName} ${model.displayName} ${model.architecture}".lowercase()
        return model.modality.equals("Vision", ignoreCase = true) ||
            "vl" in lower || "llava" in lower || "smolvlm" in lower || "pixtral" in lower ||
            "internvl" in lower || "minicpmv" in lower || "moondream" in lower || "vision" in lower
    }

    /**
     * Computes deterministic auto-pairings: returns map of `baseVlmModelId -> pairedProjector`.
     */
    fun computeAutoPairings(models: List<InstalledModelEntity>): Map<String, InstalledModelEntity> {
        val projectors = models.filter { isProjector(it) }
        if (projectors.isEmpty()) return emptyMap()
        val bases = models.filter { !isProjector(it) && isVlmCandidate(it) }
        val result = LinkedHashMap<String, InstalledModelEntity>()

        for (base in bases) {
            val baseStem = normalizeStem(base.fileName)
            // Priority 1: Exact same Hugging Face repository (skip local-only marker).
            val sameRepo = if (base.repoId.isNotBlank() && !base.repoId.equals("local", ignoreCase = true)) {
                projectors.firstOrNull { it.repoId.equals(base.repoId, ignoreCase = true) }
            } else null
            // Priority 2: Matching normalized model stem (e.g., qwen2-vl-2b <-> mmproj-qwen2-vl-2b-f16).
            val stemMatch = sameRepo ?: projectors.firstOrNull { proj ->
                val projStem = normalizeStem(proj.fileName)
                projStem.isNotEmpty() && baseStem.isNotEmpty() &&
                    (projStem in baseStem || baseStem in projStem || tokenOverlapScore(baseStem, projStem) >= 2)
            }
            if (stemMatch != null) {
                result[base.id] = stemMatch
            }
        }
        return result
    }

    /**
     * Splits installed models into:
     * - `runnableModels`: base LLMs, VLMs (with paired mmproj attached), MoE, Embeddings
     * - `unpairedProjectors`: standalone `mmproj-*.gguf` files not yet paired with a base VLM
     */
    fun partitionForRegistry(models: List<InstalledModelEntity>): Pair<List<InstalledModelEntity>, List<InstalledModelEntity>> {
        val pairings = computeAutoPairings(models)
        val pairedProjIds = pairings.values.map { it.id }.toSet()
        val runnable = models.filterNot { isProjector(it) }.map { model ->
            val paired = pairings[model.id]
            if (paired != null) {
                model.copy(
                    pairedMmprojId = paired.id,
                    pairedMmprojPath = paired.localPath,
                    modelRole = GgufModelRole.VISION_LANGUAGE_MODEL.key,
                    modality = "Vision",
                )
            } else model
        }
        val unpairedProjectors = models.filter { isProjector(it) && it.id !in pairedProjIds }
        return runnable to unpairedProjectors
    }

    private fun normalizeStem(fileName: String): String =
        fileName.lowercase()
            .removeSuffix(".gguf")
            .replace(Regex("mmproj[-_]?"), "")
            .replace(Regex("[-_]?(f16|f32|bf16|q[2-8]_[a-z0-9_]+|iq[1-4]_[a-z0-9_]+|instruct|model)$"), "")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')

    private fun tokenOverlapScore(a: String, b: String): Int {
        val ta = a.split('-').filter { it.length >= 2 }.toSet()
        val tb = b.split('-').filter { it.length >= 2 }.toSet()
        return ta.intersect(tb).size
    }
}
