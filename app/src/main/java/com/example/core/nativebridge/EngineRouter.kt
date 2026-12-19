package com.example.core.nativebridge

import com.example.data.hub.GgufTensorCompatibility
import com.example.domain.model.EnginePreference
import com.example.domain.model.EngineRouteDecision
import com.example.domain.model.GgufHeaderSummary
import com.example.domain.model.ResolvedEngine

/**
 * Pure-Kotlin automatic router that inspects GGUF version, architecture,
 * quantization version, and tensor types to choose the optimal native backend
 * (`LATEST`, `LEGACY`, or `BUNDLED_LEGACY`) with an automatic fallback engine.
 */
object EngineRouter {

    private val MODERN_ARCH_MARKERS = listOf(
        "qwen4",
        "qwen3",
        "qwen3_8",
        "qwen35",
        "gemma4",
        "gemma3",
        "llama4",
        "deepseek3",
        "glm4",
        "minimax",
        "smollm3",
        "bitnet",
        "internlm3",
        "olmo2",
        "granite",
        "command-r",
        "lfm2",
        "lfm3",
        "qwen2vl",
        "qwen2_5_vl",
        "mtp",
    )

    private val LEGACY_ARCH_MARKERS = listOf(
        "llama2",
        "falcon",
        "mpt",
        "gpt2",
        "gptj",
        "gptneox",
        "bloom",
        "refact",
        "persimmon",
        "baichuan",
        "starcoder",
        "aquila",
        "xverse",
        "orion",
    )

    fun isModernModel(header: GgufHeaderSummary?, compat: GgufTensorCompatibility?): Boolean {
        val arch = header?.architecture?.lowercase().orEmpty()
        if (compat?.hasMtpTensors == true) return true
        if (compat != null && compat.unsupportedGgmlType >= 41) return true
        if (MODERN_ARCH_MARKERS.any { it in arch }) return true
        return (header?.version ?: 3) >= 3 && !isExplicitLegacyArchitecture(arch)
    }

    fun isLegacyModel(header: GgufHeaderSummary?): Boolean {
        if (header == null) return false
        if (header.version in 1..2) return true
        if (header.quantizationVersion == 1) return true
        return isExplicitLegacyArchitecture(header.architecture.lowercase())
    }

    private fun isExplicitLegacyArchitecture(archLower: String): Boolean =
        LEGACY_ARCH_MARKERS.any { it in archLower }

    fun route(
        header: GgufHeaderSummary?,
        compat: GgufTensorCompatibility?,
        preference: EnginePreference,
        latestAvailable: Boolean,
        legacyAvailable: Boolean,
        bundledAvailable: Boolean,
    ): EngineRouteDecision {
        val availableLegacy = when {
            legacyAvailable -> ResolvedEngine.LEGACY
            bundledAvailable -> ResolvedEngine.BUNDLED_LEGACY
            else -> null
        }

        when (preference) {
            EnginePreference.LATEST -> {
                if (latestAvailable) {
                    return EngineRouteDecision(
                        preferred = ResolvedEngine.LATEST,
                        fallback = availableLegacy,
                        reason = "Manual override: Unified llama.cpp Engine (libllama_latest.so)",
                    )
                }
                val fb = availableLegacy ?: ResolvedEngine.BUNDLED_LEGACY
                return EngineRouteDecision(
                    preferred = fb,
                    fallback = null,
                    reason = "Unified engine (libllama_latest.so) is not bundled in this APK — using ${fb.shortLabel}.",
                    targetMissingInBuild = true,
                )
            }
            EnginePreference.LEGACY -> {
                if (availableLegacy != null) {
                    return EngineRouteDecision(
                        preferred = availableLegacy,
                        fallback = if (latestAvailable) ResolvedEngine.LATEST else null,
                        reason = "Manual override: ${availableLegacy.label}",
                    )
                }
                return EngineRouteDecision(
                    preferred = ResolvedEngine.LATEST,
                    fallback = null,
                    reason = "Legacy engine unavailable — using Unified llama.cpp Engine.",
                    targetMissingInBuild = true,
                )
            }
            EnginePreference.AUTO -> Unit
        }

        val arch = header?.architecture?.ifBlank { "unknown" } ?: "unknown"
        val version = header?.version ?: 3
        val modern = isModernModel(header, compat)
        val legacy = isLegacyModel(header)

        return if (legacy && !modern) {
            val preferred = availableLegacy ?: ResolvedEngine.LATEST
            val fallback = when (preferred) {
                ResolvedEngine.LEGACY, ResolvedEngine.BUNDLED_LEGACY -> if (latestAvailable) ResolvedEngine.LATEST else null
                ResolvedEngine.LATEST -> null
            }
            EngineRouteDecision(
                preferred = preferred,
                fallback = fallback,
                reason = "Smart-routed GGUF v$version ($arch) → ${preferred.shortLabel}.",
            )
        } else if (modern) {
            if (latestAvailable) {
                EngineRouteDecision(
                    preferred = ResolvedEngine.LATEST,
                    fallback = availableLegacy,
                    reason = "Smart-routed GGUF v$version ($arch) → Unified Engine.",
                )
            } else {
                val chosen = availableLegacy ?: ResolvedEngine.BUNDLED_LEGACY
                val needsNewer = compat?.isCompatible == false
                EngineRouteDecision(
                    preferred = chosen,
                    fallback = null,
                    reason = if (needsNewer) {
                        "GGUF v$version ($arch) requires Unified Engine (libllama_latest.so not compiled in this APK)."
                    } else {
                        "Smart-routed GGUF v$version ($arch) → ${chosen.label}."
                    },
                    targetMissingInBuild = needsNewer,
                )
            }
        } else {
            val preferred = if (latestAvailable) ResolvedEngine.LATEST else (availableLegacy ?: ResolvedEngine.BUNDLED_LEGACY)
            val fallback = when (preferred) {
                ResolvedEngine.LATEST -> availableLegacy
                ResolvedEngine.LEGACY, ResolvedEngine.BUNDLED_LEGACY -> if (latestAvailable) ResolvedEngine.LATEST else null
            }
            EngineRouteDecision(
                preferred = preferred,
                fallback = fallback,
                reason = "Smart-routed GGUF v$version ($arch) → ${preferred.shortLabel}.",
            )
        }
    }
}
