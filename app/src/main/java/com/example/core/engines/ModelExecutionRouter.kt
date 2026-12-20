package com.example.core.engines

import com.example.data.hub.ModelMetadataParser
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineType
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import com.example.domain.model.ModelSlot
import com.example.domain.model.ModelSlotRouteResult
import java.io.File

data class CompanionValidationResult(
    val isValid: Boolean,
    val primaryFile: File,
    val companionPath: String? = null,
    val configPath: String? = null,
    val tokensPath: String? = null,
    val espeakDataDir: String? = null,
    val diagnosticMessage: String = "",
)

data class ExecutionRoutePlan(
    val category: ModelCategory,
    val format: ModelFormat,
    val engineType: EngineType,
    val targetSlot: ModelSlot,
    val isEmbeddingMode: Boolean,
    val requiresMmproj: Boolean,
    val slotRoute: ModelSlotRouteResult,
    val companionStatus: CompanionValidationResult,
)

/**
 * Dynamic multi-modal execution router.
 *
 * Inspects file headers/extensions/metadata across all offline modalities
 * (Chat LLMs, Vision/VLM + mmproj, Embeddings/RAG, Offline TTS, Offline STT,
 * Diffusion/Vision utilities) with ZERO hardcoded LLM architecture allowlists
 * (supports GGUF v2/v3, lfm3, lfm2, llama, qwen2/3, gemma2/3, phi3/4, deepseek, etc.).
 */
object ModelExecutionRouter {

    fun resolveExecutionPlan(
        model: InstalledModelEntity,
        allInstalled: List<InstalledModelEntity> = emptyList(),
    ): ExecutionRoutePlan {
        val file = File(model.localPath)
        val parsed = if (file.exists() && file.isFile) {
            ModelMetadataParser.parse(file, model.repoId, model.expectedSizeBytes)
        } else {
            ModelMetadataParser.classifyByHint(
                fileName = model.fileName,
                combinedHint = "${model.repoId} ${model.fileName} ${model.architecture}",
            )
        }

        val category = parsed.category
        val engineType = when (category) {
            ModelCategory.TEXT_GENERATION,
            ModelCategory.SUMMARIZATION,
            ModelCategory.VISION_VLM,
            -> EngineType.LLAMA_CPP
            ModelCategory.TEXT_EMBEDDINGS ->
                if (parsed.format == ModelFormat.ONNX) EngineType.ONNX_RUNTIME else EngineType.LLAMA_CPP
            ModelCategory.TEXT_TO_SPEECH,
            ModelCategory.TEXT_TO_AUDIO_MUSIC,
            ModelCategory.TRANSLATION,
            -> when {
                parsed.format == ModelFormat.GGUF && category == ModelCategory.TEXT_TO_SPEECH -> EngineType.LLAMA_CPP
                parsed.format == ModelFormat.GGUF && category == ModelCategory.TRANSLATION -> EngineType.LLAMA_CPP
                else -> parsed.engineType
            }
            ModelCategory.SPEECH_TO_TEXT ->
                if (parsed.format == ModelFormat.ONNX) EngineType.ONNX_RUNTIME else EngineType.WHISPER_CPP
            ModelCategory.IMAGE_GENERATION -> EngineType.STABLE_DIFFUSION_CPP
            ModelCategory.IMAGE_UPSCALING,
            ModelCategory.IMAGE_DETECTION,
            ModelCategory.DEPTH_ESTIMATION,
            -> parsed.engineType
        }

        val targetSlot = when (category) {
            ModelCategory.TEXT_GENERATION,
            ModelCategory.SUMMARIZATION,
            ModelCategory.TEXT_EMBEDDINGS,
            ModelCategory.TRANSLATION,
            -> ModelSlot.CHAT_LLM
            ModelCategory.TEXT_TO_SPEECH,
            ModelCategory.TEXT_TO_AUDIO_MUSIC,
            -> ModelSlot.VOICE_TTS
            ModelCategory.SPEECH_TO_TEXT -> ModelSlot.SPEECH_STT
            ModelCategory.VISION_VLM,
            ModelCategory.IMAGE_GENERATION,
            ModelCategory.IMAGE_UPSCALING,
            ModelCategory.IMAGE_DETECTION,
            ModelCategory.DEPTH_ESTIMATION,
            -> ModelSlot.VISION
        }

        val companionStatus = validateCompanionFiles(model, category, parsed.format, allInstalled)

        val slotRoute = when (category) {
            ModelCategory.VISION_VLM -> ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = if (companionStatus.companionPath != null) "llama.cpp + mmproj" else "llama.cpp Vision",
                autoRerouted = false,
                canKeepChatLlmActive = false,
                diagnosticTitle = "Vision-Language Model (VLM)",
                diagnosticMessage = companionStatus.diagnosticMessage,
                recommendedAction = if (!companionStatus.isValid) {
                    "Download missing companion mmproj-*.gguf into the model bundle."
                } else null,
                isCompatibleWithAssignedEngine = companionStatus.isValid,
            )
            ModelCategory.TEXT_EMBEDDINGS -> ModelSlotRouteResult(
                targetSlot = ModelSlot.CHAT_LLM,
                targetEngineLabel = "${engineType.shortLabel} (embeddings=true)",
                autoRerouted = false,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Embedding / RAG Model",
                diagnosticMessage = "${model.displayName} runs in embedding-only mode (${model.embeddingLength}-d normalized vectors).",
                isCompatibleWithAssignedEngine = companionStatus.isValid,
            )
            ModelCategory.TEXT_TO_SPEECH -> ModelSlotRouteResult(
                targetSlot = ModelSlot.VOICE_TTS,
                targetEngineLabel = "ONNX Runtime TTS",
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Offline Voice (TTS) Engine",
                diagnosticMessage = companionStatus.diagnosticMessage,
                recommendedAction = if (!companionStatus.isValid) {
                    "Tap 'Download Missing Config' to fetch companion .onnx.json or tokens.txt."
                } else null,
                isCompatibleWithAssignedEngine = companionStatus.isValid,
            )
            ModelCategory.SPEECH_TO_TEXT -> ModelSlotRouteResult(
                targetSlot = ModelSlot.SPEECH_STT,
                targetEngineLabel = if (parsed.format == ModelFormat.ONNX) "ONNX STT Engine" else "Whisper Audio Engine",
                autoRerouted = true,
                canKeepChatLlmActive = true,
                diagnosticTitle = "Offline Speech-to-Text (STT)",
                diagnosticMessage = companionStatus.diagnosticMessage,
                recommendedAction = if (!companionStatus.isValid) {
                    "Download missing companion tokens.txt / tokenizer.json / config.json."
                } else null,
                isCompatibleWithAssignedEngine = companionStatus.isValid,
            )
            ModelCategory.IMAGE_GENERATION -> ModelSlotRouteResult(
                targetSlot = ModelSlot.VISION,
                targetEngineLabel = engineType.shortLabel,
                autoRerouted = true,
                canKeepChatLlmActive = false,
                diagnosticTitle = "Offline Image / Video Diffusion",
                diagnosticMessage = companionStatus.diagnosticMessage,
                recommendedAction = if (!companionStatus.isValid) {
                    "Download missing VAE, text encoder, or tokenizer companion files."
                } else null,
                isCompatibleWithAssignedEngine = companionStatus.isValid,
            )
            else -> ModelSlotRouter.classify(model)
        }

        return ExecutionRoutePlan(
            category = category,
            format = parsed.format,
            engineType = engineType,
            targetSlot = targetSlot,
            isEmbeddingMode = category == ModelCategory.TEXT_EMBEDDINGS,
            requiresMmproj = category == ModelCategory.VISION_VLM,
            slotRoute = slotRoute,
            companionStatus = companionStatus,
        )
    }

    fun validateCompanionFiles(
        model: InstalledModelEntity,
        category: ModelCategory,
        format: ModelFormat,
        allInstalled: List<InstalledModelEntity> = emptyList(),
    ): CompanionValidationResult {
        val file = File(model.localPath)
        val report = CompanionDependencyManager.preflightCheck(model, allInstalled)
        return CompanionValidationResult(
            isValid = report.missingRequired.isEmpty() && report.statusKind != CompanionStatusKind.INVALID_FILE,
            primaryFile = file,
            companionPath = report.companionPath,
            configPath = report.configPath,
            tokensPath = report.tokensPath,
            espeakDataDir = report.espeakDataDir,
            diagnosticMessage = report.summaryMessage,
        )
    }
}
