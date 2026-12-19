package com.example.core.engines

import com.example.data.hub.GgufHeaderParser
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.GgufModelRole
import com.example.domain.model.ModelSlot
import com.example.domain.model.ModelSlotRouteResult
import java.io.File

/**
 * Pure-Kotlin smart classifier & diagnostic engine that maps any downloaded or imported
 * offline AI model file to its rightful [ModelSlot] and dedicated engine, replacing
 * generic `llama.cpp` failure messages with actionable slot-aware routing notices.
 */
object ModelSlotRouter {

    private val TTS_MARKERS = listOf(
        "piper", "kokoro", "vits", "lessac", "amy", "ryan", "outetts", "parler", "bark", "tts",
    )
    private val STT_MARKERS = listOf(
        "whisper", "ggml-tiny", "ggml-base", "ggml-small", "ggml-medium", "moonshine", "sensevoice", "stt", "asr",
    )
    private val DIFFUSION_MARKERS = listOf(
        "stable-diffusion", "sd-turbo", "sdxl", "ltx-video", "wan2.1", "flux",
    )

    fun classify(model: InstalledModelEntity): ModelSlotRouteResult {
        val fileName = model.fileName
        val lower = "${model.repoId} $fileName ${model.displayName} ${model.architecture}".lowercase()
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val role = GgufModelRole.fromKey(model.modelRole)

        // 1. Voice (TTS) ONNX or TTS-specific audio models
        if (ext == "onnx" && !STT_MARKERS.any { it in lower } ||
            TTS_MARKERS.any { it in lower } ||
            model.modality.equals("TTS", ignoreCase = true) ||
            (role == GgufModelRole.AUDIO_TTS && !STT_MARKERS.any { it in lower })
        ) {
            val runtimeHint = if (ext == "onnx") "ONNX Runtime TTS" else "Dedicated TTS Engine"
            return ModelSlotRouteResult(
                targetSlot = ModelSlot.VOICE_TTS,
                targetEngineLabel = runtimeHint,
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Routed to Voice (TTS) Slot",
                diagnosticMessage = "$fileName is a neural voice synthesis model (${ext.uppercase().ifBlank { "TTS" }}). " +
                    "It belongs to the Voice (TTS) slot on $runtimeHint—not llama.cpp chat. " +
                    "Your active Chat LLM stays loaded while Voice lazy-loads on demand.",
                recommendedAction = "Tap any message's Read Aloud button or Test Voice in Monitor → Model Slots.",
                isCompatibleWithAssignedEngine = true,
            )
        }

        // 2. Speech-to-Text (STT) Whisper .bin / ONNX ASR models
        if ((ext == "bin" && STT_MARKERS.any { it in lower }) ||
            (ext == "onnx" && STT_MARKERS.any { it in lower }) ||
            STT_MARKERS.any { it in lower } ||
            model.modality.equals("Audio", ignoreCase = true)
        ) {
            return ModelSlotRouteResult(
                targetSlot = ModelSlot.SPEECH_STT,
                targetEngineLabel = if (ext == "onnx") "ONNX STT Engine" else "Whisper Audio Engine",
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Routed to Speech (STT) Slot",
                diagnosticMessage = "$fileName is a Speech-to-Text model (${ext.uppercase().ifBlank { "Audio" }}). " +
                    "It belongs to the Speech (STT) slot on the dedicated Audio Engine—not llama.cpp. " +
                    "Your Chat LLM remains untouched in RAM while Speech loads lazily on mic capture.",
                recommendedAction = "Use the microphone button in Chat; STT loads on demand and unloads after transcription.",
                isCompatibleWithAssignedEngine = true,
            )
        }

        // 3. Split GGUF shards cannot run directly in any engine
        if (GgufHeaderParser.isSplitGgufFileName(fileName) || role == GgufModelRole.SPLIT_SHARD) {
            return ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = "Blocked (Split GGUF)",
                autoRerouted = false,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Split GGUF Shard Cannot Load Standalone",
                diagnosticMessage = "$fileName is part of a multi-file split archive (-00001-of-00002.gguf).",
                recommendedAction = "Download a single merged GGUF file (Q4_K_M or IQ4_XS) instead.",
                isCompatibleWithAssignedEngine = false,
            )
        }

        // 4. Standalone CLIP / mmproj vision projectors
        if (role == GgufModelRole.VISION_PROJECTOR ||
            lower.contains("mmproj") ||
            model.architecture.equals("clip", ignoreCase = true)
        ) {
            return ModelSlotRouteResult(
                targetSlot = ModelSlot.VISION,
                targetEngineLabel = "CLIP / Multimodal Projector",
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Routed to Vision Slot (Projector)",
                diagnosticMessage = "$fileName is a CLIP Vision Projector (mmproj), not a standalone text LLM. " +
                    "Assigned to the Vision slot and auto-paired with your VLM model without replacing your text Chat LLM.",
                recommendedAction = "Pair with a Vision VLM (e.g. SmolVLM or Qwen2-VL) to ask questions about photos.",
                isCompatibleWithAssignedEngine = true,
            )
        }

        // 5. Diffusion Image/Video GGUFs belong to Studio / Vision slot, never text chat llama.cpp
        if (DIFFUSION_MARKERS.any { it in lower } ||
            model.modality.equals("Image", ignoreCase = true) ||
            model.modality.equals("Video", ignoreCase = true)
        ) {
            return ModelSlotRouteResult(
                targetSlot = ModelSlot.VISION,
                targetEngineLabel = "Studio Diffusion Pipeline",
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Routed to Vision / Studio Slot",
                diagnosticMessage = "$fileName is a diffusion generator weight, not a conversational text LLM. " +
                    "Assigned to Studio / Vision instead of loading into llama.cpp chat.",
                recommendedAction = "Open the Studio tab to queue offline generation tasks.",
                isCompatibleWithAssignedEngine = true,
            )
        }

        // 6. Base Vision-Language Model (VLM): runs Chat LLM + Vision slot together
        if (role == GgufModelRole.VISION_LANGUAGE_MODEL ||
            model.modality.equals("Vision", ignoreCase = true) ||
            !model.pairedMmprojPath.isNullOrBlank()
        ) {
            return ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = "llama.cpp + Vision (VLM)",
                autoRerouted = false,
                canKeepChatLlmActive = false,
                diagnosticTitle = "Chat + Vision Multimodal Model",
                diagnosticMessage = "$fileName is a Vision-Language Model. Loaded into Chat (LLM) with Vision slot linked.",
                isCompatibleWithAssignedEngine = true,
            )
        }

        // 7. Standard Chat LLM / MoE / Embedding (.gguf)
        return ModelSlotRouteResult(
            targetSlot = ModelSlot.CHAT_LLM,
            targetEngineLabel = if (model.isEmbeddingModel || role == GgufModelRole.EMBEDDING) {
                "llama.cpp (Embedding)"
            } else {
                "llama.cpp"
            },
            autoRerouted = false,
            canKeepChatLlmActive = false,
            diagnosticTitle = "Chat Model (llama.cpp)",
            diagnosticMessage = "$fileName belongs to the Chat (LLM) slot and runs on llama.cpp.",
            isCompatibleWithAssignedEngine = true,
        )
    }

    /**
     * Classifies a raw local file when a low-level caller (like `LlamaEngine.initModel`) needs
     * an immediate human-readable slot routing explanation instead of a generic error code.
     */
    fun classifyFilePath(file: File): ModelSlotRouteResult {
        val dummy = InstalledModelEntity(
            id = file.name,
            repoId = "local",
            displayName = file.nameWithoutExtension,
            fileName = file.name,
            localPath = file.absolutePath,
            sizeBytes = if (file.exists()) file.length() else 0L,
            quantLabel = file.extension.uppercase(),
            architecture = file.extension.lowercase(),
            contextLength = 2048,
            blockCount = 0,
            kvHeadCount = 0,
            headCount = 0,
            embeddingLength = 0,
            chatTemplate = "Auto",
        )
        return classify(dummy)
    }

    fun isChatSlotEligible(model: InstalledModelEntity): Boolean {
        val route = classify(model)
        return route.targetSlot == ModelSlot.CHAT_LLM && route.isCompatibleWithAssignedEngine
    }

    fun isTtsSlotEligible(model: InstalledModelEntity): Boolean =
        classify(model).targetSlot == ModelSlot.VOICE_TTS

    fun isSttSlotEligible(model: InstalledModelEntity): Boolean =
        classify(model).targetSlot == ModelSlot.SPEECH_STT

    fun isVisionSlotEligible(model: InstalledModelEntity): Boolean {
        val role = GgufModelRole.fromKey(model.modelRole)
        val route = classify(model)
        return route.targetSlot == ModelSlot.VISION ||
            role == GgufModelRole.VISION_LANGUAGE_MODEL ||
            model.modality.equals("Vision", ignoreCase = true) ||
            !model.pairedMmprojPath.isNullOrBlank()
    }
}
