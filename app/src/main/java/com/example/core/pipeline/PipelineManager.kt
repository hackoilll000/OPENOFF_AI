package com.example.core.pipeline

import com.example.core.engines.EngineInferParams
import com.example.core.engines.EngineInferResult
import com.example.core.engines.EngineLoadOutcome
import com.example.core.engines.EngineLoadRequest
import com.example.core.engines.MultiModalEngineHub
import com.example.core.hardware.MemoryPolicyManager
import com.example.core.hardware.RamBudgetCalculator
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.EngineType
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.HardwareProfile
import com.example.domain.model.ModalityData
import com.example.domain.model.ModalityKind
import com.example.domain.model.ModelCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

enum class PipelineExecutionMode(val label: String, val description: String) {
    SEQUENTIAL("Sequential Chain", "Chains Step N output → Step N+1 input, unloading between heavy models in Memory-Saver."),
    PARALLEL_LIGHTWEIGHT("Parallel Fan-Out", "Runs lightweight enabled steps (Embed, Translate, Detect, Depth) concurrently on worker threads."),
}

enum class PipelinePreset(val title: String, val subtitle: String, val categories: List<ModelCategory>) {
    VOICE_SUMMARY_TRANSLATE_TTS(
        title = "Voice → Whisper → Summary → Translate → TTS",
        subtitle = "Transcribe speech, summarize with LLM, translate via ONNX, and speak back.",
        categories = listOf(
            ModelCategory.SPEECH_TO_TEXT,
            ModelCategory.SUMMARIZATION,
            ModelCategory.TRANSLATION,
            ModelCategory.TEXT_TO_SPEECH,
        ),
    ),
    CAMERA_DETECT_DEPTH_VLM_UPSCALE(
        title = "Image → Detect → Depth → VLM → Upscale",
        subtitle = "Detect objects (TFLite), estimate depth (ONNX), describe (VLM), upscale 2×.",
        categories = listOf(
            ModelCategory.IMAGE_DETECTION,
            ModelCategory.DEPTH_ESTIMATION,
            ModelCategory.VISION_VLM,
            ModelCategory.IMAGE_UPSCALING,
        ),
    ),
    PARALLEL_LIGHTWEIGHT_ANALYSIS(
        title = "Embed + Translate + TTS (Parallel-Ready)",
        subtitle = "Run lightweight analysis, translation, and speech synthesis together.",
        categories = listOf(
            ModelCategory.TEXT_EMBEDDINGS,
            ModelCategory.TRANSLATION,
            ModelCategory.TEXT_TO_SPEECH,
        ),
    ),
}

data class PipelineStep(
    val id: String = UUID.randomUUID().toString().take(8),
    val category: ModelCategory,
    val modelId: String? = null,
    val modelDisplayName: String = "Auto-Assign / Built-in Engine",
    val engineType: EngineType = category.recommendedRuntime,
    val enabled: Boolean = true,
    val targetLanguage: String = "Hindi",
)

enum class StepExecutionStatus {
    PENDING,
    LOADING,
    RUNNING,
    COMPLETED,
    SKIPPED,
    ERROR,
}

data class PipelineStepOutcome(
    val stepId: String,
    val category: ModelCategory,
    val status: StepExecutionStatus,
    val engineUsed: EngineType = category.recommendedRuntime,
    val durationMs: Long = 0L,
    val outputPreview: String = "",
    val outputData: ModalityData? = null,
    val unloadedAfterStep: Boolean = false,
)

data class PipelineValidationResult(
    val valid: Boolean,
    val warnings: List<String> = emptyList(),
)

data class PipelineUiState(
    val steps: List<PipelineStep> = PipelinePreset.VOICE_SUMMARY_TRANSLATE_TTS.categories.map { cat ->
        PipelineStep(category = cat)
    },
    val executionMode: PipelineExecutionMode = PipelineExecutionMode.SEQUENTIAL,
    val isRunning: Boolean = false,
    val stepOutcomes: Map<String, PipelineStepOutcome> = emptyMap(),
    val finalOutput: ModalityData? = null,
    val statusSummary: String = "Ready — toggle steps ON/OFF or tap a preset chain.",
    val totalElapsedMs: Long = 0L,
)

/**
 * Reactive, Coroutines + StateFlow multi-modal workflow engine orchestrating
 * sequential (`Output -> Input`) and concurrent (`Dispatchers.Default`) execution
 * across all 12 AI categories with Memory-Saver sequential unloading & OOM protection.
 */
class PipelineManager(
    private val engineHub: MultiModalEngineHub,
) {
    private val _state = MutableStateFlow(PipelineUiState())
    val state: StateFlow<PipelineUiState> = _state.asStateFlow()

    private val _lifecycleLog = MutableStateFlow<List<String>>(emptyList())
    val lifecycleLog: StateFlow<List<String>> = _lifecycleLog.asStateFlow()

    fun setSteps(steps: List<PipelineStep>) {
        _state.update { it.copy(steps = steps, stepOutcomes = emptyMap(), statusSummary = "${steps.count { s -> s.enabled }} active step(s) configured.") }
    }

    fun applyPreset(preset: PipelinePreset, installedModels: List<InstalledModelEntity>) {
        val built = preset.categories.map { cat ->
            val match = installedModels.firstOrNull { engineHub.resolveCategory(it) == cat }
            PipelineStep(
                category = cat,
                modelId = match?.id,
                modelDisplayName = match?.displayName ?: "Auto (${cat.recommendedRuntime.shortLabel})",
                engineType = match?.let { engineHub.resolveEngineType(it, cat) } ?: cat.recommendedRuntime,
                enabled = true,
            )
        }
        _state.update {
            it.copy(
                steps = built,
                executionMode = if (preset == PipelinePreset.PARALLEL_LIGHTWEIGHT_ANALYSIS) {
                    PipelineExecutionMode.PARALLEL_LIGHTWEIGHT
                } else {
                    PipelineExecutionMode.SEQUENTIAL
                },
                stepOutcomes = emptyMap(),
                statusSummary = "Loaded preset: ${preset.title}",
            )
        }
    }

    fun addStep(category: ModelCategory, model: InstalledModelEntity? = null) {
        val step = PipelineStep(
            category = category,
            modelId = model?.id,
            modelDisplayName = model?.displayName ?: "Auto (${category.recommendedRuntime.shortLabel})",
            engineType = model?.let { engineHub.resolveEngineType(it, category) } ?: category.recommendedRuntime,
            enabled = true,
        )
        _state.update { it.copy(steps = it.steps + step) }
    }

    fun toggleStep(stepId: String, enabled: Boolean) {
        _state.update { cur ->
            cur.copy(steps = cur.steps.map { if (it.id == stepId) it.copy(enabled = enabled) else it })
        }
    }

    fun removeStep(stepId: String) {
        _state.update { cur ->
            cur.copy(steps = cur.steps.filterNot { it.id == stepId })
        }
    }

    fun moveStep(stepId: String, delta: Int) {
        _state.update { cur ->
            val list = cur.steps.toMutableList()
            val idx = list.indexOfFirst { it.id == stepId }
            if (idx < 0) return@update cur
            val target = (idx + delta).coerceIn(0, list.lastIndex)
            if (target == idx) return@update cur
            val item = list.removeAt(idx)
            list.add(target, item)
            cur.copy(steps = list)
        }
    }

    fun assignModelToStep(stepId: String, model: InstalledModelEntity?) {
        _state.update { cur ->
            cur.copy(
                steps = cur.steps.map { step ->
                    if (step.id == stepId) {
                        step.copy(
                            modelId = model?.id,
                            modelDisplayName = model?.displayName ?: "Auto (${step.category.recommendedRuntime.shortLabel})",
                            engineType = model?.let { engineHub.resolveEngineType(it, step.category) } ?: step.category.recommendedRuntime,
                        )
                    } else step
                },
            )
        }
    }

    fun setExecutionMode(mode: PipelineExecutionMode) {
        _state.update { it.copy(executionMode = mode) }
    }

    fun validatePipeline(initialInput: ModalityData): PipelineValidationResult {
        val active = _state.value.steps.filter { it.enabled }
        if (active.isEmpty()) {
            return PipelineValidationResult(valid = false, warnings = listOf("Enable at least one pipeline step."))
        }
        val warnings = mutableListOf<String>()
        if (_state.value.executionMode == PipelineExecutionMode.SEQUENTIAL) {
            var currentModality = initialInput.kind
            for ((index, step) in active.withIndex()) {
                val expected = step.category.expectedInput
                val adaptable = ModalityData.adaptOrNull(
                    ModalityData.Text(""),
                    expected,
                ) != null || currentModality == expected ||
                    currentModality == ModalityKind.MULTIMODAL ||
                    expected == ModalityKind.TEXT
                if (!adaptable && index == 0) {
                    warnings += "Step 1 (${step.category.badgeLabel}) prefers $expected input (auto-bridged via MultiModal adapter)."
                }
                currentModality = step.category.outputModality
            }
        }
        return PipelineValidationResult(valid = true, warnings = warnings)
    }

    suspend fun runPipeline(
        initialInput: ModalityData,
        installedModels: List<InstalledModelEntity>,
        profile: HardwareProfile,
    ) {
        val activeSteps = _state.value.steps.filter { it.enabled }
        if (activeSteps.isEmpty()) {
            _state.update { it.copy(statusSummary = "Enable at least one model step before running.") }
            return
        }
        val startAll = System.currentTimeMillis()
        _lifecycleLog.value = emptyList()
        _state.update {
            it.copy(
                isRunning = true,
                stepOutcomes = activeSteps.associate { s ->
                    s.id to PipelineStepOutcome(s.id, s.category, StepExecutionStatus.PENDING)
                },
                statusSummary = "Executing ${activeSteps.size}-step pipeline (${it.executionMode.label})…",
            )
        }

        try {
            val mode = _state.value.executionMode
            val policy = MemoryPolicyManager.executionPolicy.value
            val canParallel = mode == PipelineExecutionMode.PARALLEL_LIGHTWEIGHT &&
                activeSteps.all { it.category.isLightweight } &&
                RamBudgetCalculator.computeEffectiveAvailableWithZram(
                    profile.availableRamBytes,
                    profile.swapTotalBytes,
                    profile.tier,
                ) >= 512L * 1024L * 1024L

            if (canParallel) {
                runParallel(activeSteps, initialInput, installedModels, profile, policy)
            } else {
                runSequential(activeSteps, initialInput, installedModels, profile, policy)
            }
            val totalMs = (System.currentTimeMillis() - startAll).coerceAtLeast(1L)
            _state.update { cur ->
                cur.copy(
                    isRunning = false,
                    totalElapsedMs = totalMs,
                    statusSummary = "Completed ${activeSteps.size} step(s) in ${totalMs} ms (${policy.label}).",
                )
            }
        } catch (ce: CancellationException) {
            _state.update { it.copy(isRunning = false, statusSummary = "Pipeline cancelled.") }
            throw ce
        } catch (oom: OutOfMemoryError) {
            engineHub.unloadNonPrimaryEngines("Pipeline OOM safeguard")
            _state.update {
                it.copy(
                    isRunning = false,
                    statusSummary = "Out of memory during pipeline — secondary models released safely.",
                )
            }
        } catch (t: Throwable) {
            _state.update {
                it.copy(
                    isRunning = false,
                    statusSummary = "Pipeline error: ${t.message ?: t.javaClass.simpleName}",
                )
            }
        }
    }

    private suspend fun runSequential(
        activeSteps: List<PipelineStep>,
        initialInput: ModalityData,
        installedModels: List<InstalledModelEntity>,
        profile: HardwareProfile,
        policy: ExecutionMemoryPolicy,
    ) {
        var currentData: ModalityData = initialInput
        var accumulatedBundle = (initialInput as? ModalityData.MultiModalBundle)
            ?: ModalityData.MultiModalBundle(
                text = (initialInput as? ModalityData.Text)?.value.orEmpty(),
                image = (initialInput as? ModalityData.ImageBitmap)?.bitmap,
                audio = (initialInput as? ModalityData.AudioPCM),
            )

        for (step in activeSteps) {
            val outcome = executeSingleStep(
                step = step,
                rawInput = ModalityData.adaptOrNull(currentData, step.category.expectedInput) ?: currentData,
                installedModels = installedModels,
                profile = profile,
                policy = policy,
            )
            _state.update { cur ->
                cur.copy(stepOutcomes = cur.stepOutcomes + (step.id to outcome))
            }
            if (outcome.outputData != null) {
                currentData = outcome.outputData
                accumulatedBundle = when (val d = outcome.outputData) {
                    is ModalityData.Text -> accumulatedBundle.copy(text = d.value)
                    is ModalityData.ImageBitmap -> accumulatedBundle.copy(image = d.bitmap)
                    is ModalityData.AudioPCM -> accumulatedBundle.copy(audio = d)
                    is ModalityData.BoundingBoxes -> accumulatedBundle.copy(boxes = d.boxes)
                    is ModalityData.FloatArray -> accumulatedBundle.copy(floats = d.values)
                    is ModalityData.MultiModalBundle -> d
                }
            }
        }
        _state.update { it.copy(finalOutput = currentData) }
    }

    private suspend fun runParallel(
        activeSteps: List<PipelineStep>,
        initialInput: ModalityData,
        installedModels: List<InstalledModelEntity>,
        profile: HardwareProfile,
        policy: ExecutionMemoryPolicy,
    ) = coroutineScope {
        val deferred = activeSteps.map { step ->
            async(Dispatchers.Default) {
                val inputForStep = ModalityData.adaptOrNull(initialInput, step.category.expectedInput) ?: initialInput
                val out = executeSingleStep(step, inputForStep, installedModels, profile, policy)
                step.id to out
            }
        }
        val completed = deferred.awaitAll()
        val outcomesMap = completed.toMap()
        val mergedSummary = completed.joinToString("\n\n") { (_, o) ->
            "[${o.category.badgeLabel}] ${o.outputPreview}"
        }
        _state.update { cur ->
            cur.copy(
                stepOutcomes = cur.stepOutcomes + outcomesMap,
                finalOutput = ModalityData.Text(mergedSummary, sourceCategory = "PARALLEL"),
            )
        }
    }

    private suspend fun executeSingleStep(
        step: PipelineStep,
        rawInput: ModalityData,
        installedModels: List<InstalledModelEntity>,
        profile: HardwareProfile,
        policy: ExecutionMemoryPolicy,
    ): PipelineStepOutcome {
        val model = step.modelId?.let { id -> installedModels.firstOrNull { it.id == id } }
            ?: installedModels.firstOrNull { engineHub.resolveCategory(it) == step.category }
        val engine = engineHub.engineFor(step.category, model?.let { engineHub.resolveEngineType(it, step.category) } ?: step.engineType)

        _state.update { cur ->
            cur.copy(
                stepOutcomes = cur.stepOutcomes + (
                    step.id to PipelineStepOutcome(step.id, step.category, StepExecutionStatus.LOADING, engine.engineType)
                ),
            )
        }

        // Load assigned model via mmap if available & not already active
        if (model != null && engine.loadedModelId() != model.id) {
            appendLog("LOAD ${step.category.badgeLabel}: ${model.displayName} (${engine.engineType.shortLabel}, mmap)")
            val guard = RamBudgetCalculator.evaluateWithPolicy(
                modelFileBytes = model.sizeBytes,
                availableRamBytes = profile.availableRamBytes,
                swapTotalBytes = profile.swapTotalBytes,
                tier = profile.tier,
                useMmap = true,
                disableGuardrail = MemoryPolicyManager.disableRamGuardrail.value,
            )
            val (decT, preT) = RamBudgetCalculator.computeThreadPolicy(profile, com.example.domain.model.PowerMode.BALANCED)
            val stepThreads = maxOf(decT, preT).coerceIn(1, 8)
            when (
                val loadRes = engine.load(
                    EngineLoadRequest(
                        model = model,
                        category = step.category,
                        useMmap = true,
                        bypassGuardrail = MemoryPolicyManager.disableRamGuardrail.value,
                        nCtx = guard.adjustedCtx,
                        nThreads = stepThreads,
                        guardrailDecision = guard,
                    ),
                )
            ) {
                is EngineLoadOutcome.NeedsGuardrailOverride -> {
                    return PipelineStepOutcome(
                        stepId = step.id,
                        category = step.category,
                        status = StepExecutionStatus.ERROR,
                        engineUsed = engine.engineType,
                        outputPreview = "Guardrail: ${loadRes.decision.explanation}",
                    )
                }
                is EngineLoadOutcome.Failed -> {
                    // Lightweight categories can still execute fallback pass if native model not loaded yet
                    appendLog("NOTICE ${step.category.badgeLabel}: ${loadRes.reason}")
                }
                is EngineLoadOutcome.Loaded -> Unit
            }
        }

        _state.update { cur ->
            cur.copy(
                stepOutcomes = cur.stepOutcomes + (
                    step.id to PipelineStepOutcome(step.id, step.category, StepExecutionStatus.RUNNING, engine.engineType)
                ),
            )
        }

        val inferRes = engine.infer(
            input = rawInput,
            category = step.category,
            params = EngineInferParams(targetLanguage = step.targetLanguage),
        )

        var didUnload = false
        val shouldUnload = MemoryPolicyManager.shouldUnloadAfterStep(step.category.isLightweight)
        if (shouldUnload && (model != null || !step.category.isLightweight)) {
            engine.unload("Memory-Saver step cleanup")
            didUnload = true
            appendLog("UNLOAD ${step.category.badgeLabel}: Memory-Saver freed RAM (${policy.label})")
        }

        return when (inferRes) {
            is EngineInferResult.Success -> PipelineStepOutcome(
                stepId = step.id,
                category = step.category,
                status = StepExecutionStatus.COMPLETED,
                engineUsed = inferRes.engineUsed,
                durationMs = inferRes.durationMs,
                outputPreview = inferRes.output.asSummaryText(),
                outputData = inferRes.output,
                unloadedAfterStep = didUnload,
            )
            is EngineInferResult.Failure -> PipelineStepOutcome(
                stepId = step.id,
                category = step.category,
                status = StepExecutionStatus.ERROR,
                engineUsed = engine.engineType,
                outputPreview = inferRes.message,
                unloadedAfterStep = didUnload,
            )
        }
    }

    private fun appendLog(entry: String) {
        _lifecycleLog.update { (it + entry).takeLast(32) }
    }
}
