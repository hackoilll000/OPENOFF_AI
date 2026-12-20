package com.example.core.engines

import com.example.data.download.ModelDownloadManager
import com.example.data.hub.GgufHeaderParser
import com.example.data.hub.HubModelFile
import com.example.data.hub.ModelMetadataParser
import com.example.data.local.InstalledModelEntity
import com.example.domain.model.GgufModelRole
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import java.io.File
import java.util.Locale

enum class CompanionStatusKind {
    READY,
    MISSING_REQUIRED,
    MISSING_OPTIONAL,
    INVALID_FILE,
}

data class CompanionRequirement(
    val key: String,
    val displayName: String,
    val expectedFileName: String,
    val required: Boolean,
    val isPresent: Boolean,
    val resolvedPath: String? = null,
    val remoteDownloadUrl: String? = null,
    val remoteSizeBytes: Long = 0L,
    val targetRelativePath: String = expectedFileName,
)

data class CompanionPreflightReport(
    val model: InstalledModelEntity,
    val detectedFormat: ModelFormat,
    val detectedCategory: ModelCategory,
    val statusKind: CompanionStatusKind,
    val bundleDir: File,
    val requirements: List<CompanionRequirement>,
    val missingRequired: List<CompanionRequirement>,
    val missingOptional: List<CompanionRequirement>,
    val companionPath: String? = null,
    val configPath: String? = null,
    val tokensPath: String? = null,
    val tokenizerPath: String? = null,
    val vaePath: String? = null,
    val textEncoderPath: String? = null,
    val espeakDataDir: String? = null,
    val summaryMessage: String,
)

/**
 * Universal Companion-File & Dependency Manager across all offline model modalities:
 * - Auto-detects format (`.gguf`, `.onnx`, `.safetensors`, `.tflite`, `.bin`, `.param`)
 * - Validates required & optional companion files in the model's bundle folder before load
 * - Plans full-bundle downloads from Hugging Face so weights + configs land together cleanly
 * - Generates safe recovery actions ("Download Missing Config" or "Attach Local File") without crashing
 */
object CompanionDependencyManager {

    private val COMPONENT_FOLDER_PREFIXES = setOf(
        "vae",
        "text_encoder",
        "text_encoder_2",
        "tokenizer",
        "tokenizer_2",
        "scheduler",
        "espeak-ng-data",
    )

    fun preflightCheck(
        model: InstalledModelEntity,
        allInstalled: List<InstalledModelEntity> = emptyList(),
        repoBundleFiles: List<HubModelFile> = emptyList(),
    ): CompanionPreflightReport {
        val file = File(model.localPath)
        val bundleDir = file.parentFile ?: File(".")
        val parsed = if (file.exists() && file.isFile && file.length() > 0L) {
            ModelMetadataParser.parse(file, model.repoId, model.expectedSizeBytes)
        } else {
            val fmt = ModelMetadataParser.detectFormat(file)
            ModelMetadataParser.classifyByHint(
                fileName = model.fileName,
                combinedHint = "${model.repoId} ${model.fileName} ${model.architecture}",
                format = if (fmt != ModelFormat.UNKNOWN) fmt else ModelFormat.fromKey(model.modelFormat),
            )
        }

        val format = parsed.format
        val category = resolveEffectiveCategory(model, parsed.category, format)

        if (!file.exists() || !file.isFile || file.length() < 4L) {
            val primaryMissing = CompanionRequirement(
                key = "primary_weight",
                displayName = "Primary Model Weight (${model.fileName})",
                expectedFileName = model.fileName,
                required = true,
                isPresent = false,
                targetRelativePath = model.fileName,
            )
            return CompanionPreflightReport(
                model = model,
                detectedFormat = format,
                detectedCategory = category,
                statusKind = CompanionStatusKind.INVALID_FILE,
                bundleDir = bundleDir,
                requirements = listOf(primaryMissing),
                missingRequired = listOf(primaryMissing),
                missingOptional = emptyList(),
                summaryMessage = "Model file missing or empty on disk: ${model.fileName}",
            )
        }

        val reqs = mutableListOf<CompanionRequirement>()
        var companionPath: String? = null
        var configPath: String? = null
        var tokensPath: String? = null
        var tokenizerPath: String? = null
        var vaePath: String? = null
        var textEncoderPath: String? = null
        val espeakDir = File(bundleDir, "espeak-ng-data").takeIf { it.exists() && it.isDirectory }

        val stem = stripModelExtension(file.name)
        val matchingRepoFiles = repoBundleFiles.filter { it.repoId.equals(model.repoId, ignoreCase = true) }

        fun findRemote(vararg predicates: (HubModelFile) -> Boolean): HubModelFile? {
            for (pred in predicates) {
                val hit = matchingRepoFiles.firstOrNull { pred(it) }
                if (hit != null) return hit
            }
            return null
        }

        when {
            category == ModelCategory.VISION_VLM -> {
                val explicitMmproj = model.pairedMmprojPath?.takeIf { File(it).exists() }
                val siblingMmproj = bundleDir.listFiles()?.firstOrNull { candidate ->
                    candidate.isFile &&
                        candidate.name.contains("mmproj", ignoreCase = true) &&
                        candidate.name.endsWith(".gguf", ignoreCase = true)
                }?.absolutePath
                val repoMmproj = allInstalled.firstOrNull { candidate ->
                    candidate.id != model.id &&
                        candidate.repoId == model.repoId &&
                        (candidate.fileName.contains("mmproj", ignoreCase = true) ||
                            candidate.modelRole == GgufModelRole.VISION_PROJECTOR.key) &&
                        File(candidate.localPath).exists()
                }?.localPath

                companionPath = explicitMmproj ?: siblingMmproj ?: repoMmproj
                val remoteMmproj = findRemote(
                    { it.fileName.contains("mmproj", ignoreCase = true) && it.fileName.endsWith(".gguf", ignoreCase = true) && it.fileName.contains("q8_0", ignoreCase = true) },
                    { it.fileName.contains("mmproj", ignoreCase = true) && it.fileName.endsWith(".gguf", ignoreCase = true) && it.fileName.contains("f16", ignoreCase = true) },
                    { it.fileName.contains("mmproj", ignoreCase = true) && it.fileName.endsWith(".gguf", ignoreCase = true) },
                )
                val mmprojValid = companionPath?.let { path ->
                    val mf = File(path)
                    mf.exists() && GgufHeaderParser.parseFile(mf, maxBytes = 64 * 1024) != null
                } ?: false
                reqs += CompanionRequirement(
                    key = "mmproj",
                    displayName = "Vision Projector (mmproj-*.gguf)",
                    expectedFileName = remoteMmproj?.fileName ?: "mmproj-model-f16.gguf",
                    required = true,
                    isPresent = mmprojValid,
                    resolvedPath = companionPath,
                    remoteDownloadUrl = remoteMmproj?.downloadUrl,
                    remoteSizeBytes = remoteMmproj?.sizeBytes ?: 0L,
                    targetRelativePath = remoteMmproj?.fileName ?: "mmproj-model-f16.gguf",
                )

                val cfg = findLocalInBundle(bundleDir, "config.json", "${stem}.config.json")
                configPath = cfg?.absolutePath
                val remoteCfg = findRemote({ it.fileName.equals("config.json", ignoreCase = true) })
                reqs += CompanionRequirement(
                    key = "config",
                    displayName = "Model Config (config.json)",
                    expectedFileName = "config.json",
                    required = false,
                    isPresent = cfg != null,
                    resolvedPath = configPath,
                    remoteDownloadUrl = remoteCfg?.downloadUrl,
                    remoteSizeBytes = remoteCfg?.sizeBytes ?: 0L,
                )
            }

            category == ModelCategory.TEXT_TO_SPEECH -> {
                if (format != ModelFormat.ONNX && format != ModelFormat.SAFETENSORS && !file.extension.equals("onnx", ignoreCase = true)) {
                    val invalidFormatReq = CompanionRequirement(
                        key = "tts_format",
                        displayName = "ONNX Voice Weight (.onnx)",
                        expectedFileName = "$stem.onnx",
                        required = true,
                        isPresent = false,
                        targetRelativePath = "$stem.onnx",
                    )
                    return CompanionPreflightReport(
                        model = model,
                        detectedFormat = format,
                        detectedCategory = category,
                        statusKind = CompanionStatusKind.INVALID_FILE,
                        bundleDir = bundleDir,
                        requirements = listOf(invalidFormatReq),
                        missingRequired = listOf(invalidFormatReq),
                        missingOptional = emptyList(),
                        summaryMessage = "Unsupported offline TTS format '${file.extension}'. Use ONNX (.onnx + .onnx.json / tokens.txt).",
                    )
                }

                val isSherpaOrKokoro = file.name.contains("kokoro", ignoreCase = true) ||
                    file.name.contains("vits", ignoreCase = true) ||
                    model.repoId.contains("sherpa", ignoreCase = true) ||
                    model.repoId.contains("kokoro", ignoreCase = true)

                val onnxJson = findLocalInBundle(
                    bundleDir,
                    "${file.name}.json",
                    "$stem.json",
                    "config.json",
                )
                val tokensFile = findLocalInBundle(
                    bundleDir,
                    "tokens.txt",
                    "$stem.tokens.txt",
                    "${stem}-tokens.txt",
                )
                configPath = onnxJson?.absolutePath
                tokensPath = tokensFile?.absolutePath

                val remoteJson = findRemote(
                    { it.fileName.equals("${file.name}.json", ignoreCase = true) },
                    { it.fileName.equals("$stem.json", ignoreCase = true) },
                    { it.fileName.equals("config.json", ignoreCase = true) },
                ) ?: if (model.repoId.contains('/')) {
                    HubModelFile(
                        repoId = model.repoId,
                        path = "${file.name}.json",
                        fileName = "${file.name}.json",
                        sizeBytes = 0L,
                        sha256Oid = null,
                        quantLabel = "CONFIG",
                        downloadUrl = inferFallbackUrl(model, "${file.name}.json", appendExt = ".json"),
                        isCompanion = true,
                    )
                } else null

                val remoteTokens = findRemote(
                    { it.fileName.equals("tokens.txt", ignoreCase = true) },
                    { it.fileName.equals("$stem.tokens.txt", ignoreCase = true) },
                ) ?: if (model.repoId.contains('/')) {
                    HubModelFile(
                        repoId = model.repoId,
                        path = "tokens.txt",
                        fileName = "tokens.txt",
                        sizeBytes = 0L,
                        sha256Oid = null,
                        quantLabel = "CONFIG",
                        downloadUrl = inferFallbackUrl(model, "tokens.txt"),
                        isCompanion = true,
                    )
                } else null

                val hasAnyTtsCompanion = onnxJson != null || tokensFile != null
                reqs += CompanionRequirement(
                    key = "tts_config",
                    displayName = if (isSherpaOrKokoro) "Voice Config (config.json / .onnx.json)" else "Piper Phoneme Config (.onnx.json)",
                    expectedFileName = "${file.name}.json",
                    required = !isSherpaOrKokoro && onnxJson == null,
                    isPresent = onnxJson != null || (isSherpaOrKokoro && tokensFile != null),
                    resolvedPath = configPath,
                    remoteDownloadUrl = remoteJson?.downloadUrl,
                    remoteSizeBytes = remoteJson?.sizeBytes ?: 0L,
                    targetRelativePath = remoteJson?.fileName ?: "${file.name}.json",
                )
                reqs += CompanionRequirement(
                    key = "tokens",
                    displayName = "Phoneme / Token Vocabulary (tokens.txt)",
                    expectedFileName = "tokens.txt",
                    required = isSherpaOrKokoro && !hasAnyTtsCompanion,
                    isPresent = tokensFile != null || (!isSherpaOrKokoro && onnxJson != null),
                    resolvedPath = tokensPath,
                    remoteDownloadUrl = remoteTokens?.downloadUrl,
                    remoteSizeBytes = remoteTokens?.sizeBytes ?: 0L,
                    targetRelativePath = "tokens.txt",
                )
            }

            category == ModelCategory.SPEECH_TO_TEXT -> {
                val tokensFile = findLocalInBundle(
                    bundleDir,
                    "tokens.txt",
                    "$stem.tokens.txt",
                    "${stem.substringBefore('-')}-tokens.txt",
                    "${stem.removeSuffix("-encoder").removeSuffix("-decoder").removeSuffix(".int8")}-tokens.txt",
                )
                val tokenizerFile = findLocalInBundle(bundleDir, "tokenizer.json", "vocab.json")
                val cfgFile = findLocalInBundle(bundleDir, "config.json")
                tokensPath = tokensFile?.absolutePath
                tokenizerPath = tokenizerFile?.absolutePath
                configPath = cfgFile?.absolutePath

                val remoteTokens = findRemote(
                    { it.fileName.equals("tokens.txt", ignoreCase = true) },
                    { it.fileName.endsWith("tokens.txt", ignoreCase = true) },
                )
                val remoteTokenizer = findRemote(
                    { it.fileName.equals("tokenizer.json", ignoreCase = true) },
                    { it.fileName.equals("vocab.json", ignoreCase = true) },
                )
                val remoteCfg = findRemote({ it.fileName.equals("config.json", ignoreCase = true) })

                val isOnnxOrSafetensorsAsr = format == ModelFormat.ONNX || format == ModelFormat.SAFETENSORS
                val hasVocabCompanion = tokensFile != null || tokenizerFile != null || cfgFile != null

                if (isOnnxOrSafetensorsAsr) {
                    val isWhisperEncoderOnly = file.name.contains("encoder", ignoreCase = true)
                    if (isWhisperEncoderOnly) {
                        val decoderCandidate = bundleDir.listFiles()?.firstOrNull { f ->
                            f.isFile && f.name.contains("decoder", ignoreCase = true) && f.name.endsWith(".onnx", ignoreCase = true)
                        }
                        val remoteDecoder = findRemote(
                            { it.fileName.contains("decoder", ignoreCase = true) && it.fileName.endsWith(".onnx", ignoreCase = true) },
                        )
                        reqs += CompanionRequirement(
                            key = "stt_decoder",
                            displayName = "ASR Decoder Weights (*decoder*.onnx)",
                            expectedFileName = remoteDecoder?.fileName ?: file.name.replace("encoder", "decoder", ignoreCase = true),
                            required = true,
                            isPresent = decoderCandidate != null,
                            resolvedPath = decoderCandidate?.absolutePath,
                            remoteDownloadUrl = remoteDecoder?.downloadUrl,
                            remoteSizeBytes = remoteDecoder?.sizeBytes ?: 0L,
                            targetRelativePath = remoteDecoder?.fileName ?: file.name.replace("encoder", "decoder", ignoreCase = true),
                        )
                    }

                    reqs += CompanionRequirement(
                        key = "tokens",
                        displayName = if (format == ModelFormat.SAFETENSORS) "Tokenizer / Vocab (tokenizer.json / tokens.txt)" else "ASR Tokens (tokens.txt / tokenizer.json)",
                        expectedFileName = remoteTokens?.fileName ?: remoteTokenizer?.fileName ?: "tokens.txt",
                        required = !hasVocabCompanion,
                        isPresent = tokensFile != null || tokenizerFile != null,
                        resolvedPath = tokensPath ?: tokenizerPath,
                        remoteDownloadUrl = remoteTokens?.downloadUrl ?: remoteTokenizer?.downloadUrl ?: if (model.repoId.contains('/')) inferFallbackUrl(model, "tokens.txt") else null,
                        remoteSizeBytes = remoteTokens?.sizeBytes ?: remoteTokenizer?.sizeBytes ?: 0L,
                        targetRelativePath = remoteTokens?.fileName ?: remoteTokenizer?.fileName ?: "tokens.txt",
                    )
                    reqs += CompanionRequirement(
                        key = "config",
                        displayName = "ASR Config (config.json)",
                        expectedFileName = "config.json",
                        required = format == ModelFormat.SAFETENSORS && cfgFile == null && !hasVocabCompanion,
                        isPresent = cfgFile != null,
                        resolvedPath = configPath,
                        remoteDownloadUrl = remoteCfg?.downloadUrl ?: if (model.repoId.contains('/')) inferFallbackUrl(model, "config.json") else null,
                        remoteSizeBytes = remoteCfg?.sizeBytes ?: 0L,
                    )
                } else {
                    // Whisper .gguf / .bin stores mel filters + vocab internally; list optional companions cleanly.
                    reqs += CompanionRequirement(
                        key = "tokens",
                        displayName = "Optional Vocabulary Override (tokens.txt)",
                        expectedFileName = "tokens.txt",
                        required = false,
                        isPresent = tokensFile != null,
                        resolvedPath = tokensPath,
                        remoteDownloadUrl = remoteTokens?.downloadUrl,
                        remoteSizeBytes = remoteTokens?.sizeBytes ?: 0L,
                    )
                }
            }

            category == ModelCategory.IMAGE_GENERATION ||
                category == ModelCategory.IMAGE_UPSCALING && format == ModelFormat.SAFETENSORS -> {
                val rootDir = resolveDiffusionBundleRoot(file, bundleDir)
                val isModularBundle = format == ModelFormat.SAFETENSORS ||
                    rootDir.resolve("model_index.json").exists() ||
                    rootDir.resolve("vae").exists() ||
                    rootDir.resolve("text_encoder").exists() ||
                    matchingRepoFiles.any {
                        val p = it.path.lowercase(Locale.US)
                        p.startsWith("vae/") || p.startsWith("text_encoder/") || p == "model_index.json"
                    }

                val modelIndex = findDiffusionFile(rootDir, "model_index.json", "config.json")
                val vaeFile = findDiffusionComponentWeight(rootDir, listOf("vae", "taesd"))
                val textEncFile = findDiffusionComponentWeight(rootDir, listOf("text_encoder", "text_encoder_2", "clip", "t5"))
                val tokFile = findDiffusionFile(
                    rootDir,
                    "tokenizer.json",
                    "tokenizer/tokenizer.json",
                    "vocab.json",
                    "tokenizer/vocab.json",
                )

                configPath = modelIndex?.absolutePath
                vaePath = vaeFile?.absolutePath
                textEncoderPath = textEncFile?.absolutePath
                tokenizerPath = tokFile?.absolutePath

                val remoteIndex = findRemote(
                    { it.path.equals("model_index.json", ignoreCase = true) },
                    { it.fileName.equals("config.json", ignoreCase = true) },
                )
                val remoteVae = findRemote(
                    { it.path.lowercase(Locale.US).startsWith("vae/") && isWeightFile(it.fileName) },
                    { it.fileName.lowercase(Locale.US).contains("vae") && isWeightFile(it.fileName) },
                    { it.fileName.lowercase(Locale.US).contains("taesd") && isWeightFile(it.fileName) },
                )
                val remoteEnc = findRemote(
                    { it.path.lowercase(Locale.US).startsWith("text_encoder/") && isWeightFile(it.fileName) },
                    { (it.fileName.lowercase(Locale.US).contains("clip") || it.fileName.lowercase(Locale.US).contains("t5")) && isWeightFile(it.fileName) },
                )
                val remoteTok = findRemote(
                    { it.path.lowercase(Locale.US).endsWith("tokenizer.json") },
                    { it.path.lowercase(Locale.US).endsWith("vocab.json") },
                )

                reqs += CompanionRequirement(
                    key = "config",
                    displayName = "Pipeline Index (model_index.json / config.json)",
                    expectedFileName = remoteIndex?.path ?: "model_index.json",
                    required = isModularBundle,
                    isPresent = modelIndex != null,
                    resolvedPath = configPath,
                    remoteDownloadUrl = remoteIndex?.downloadUrl ?: if (isModularBundle && model.repoId.contains('/')) inferFallbackUrl(model, "model_index.json") else null,
                    remoteSizeBytes = remoteIndex?.sizeBytes ?: 0L,
                    targetRelativePath = remoteIndex?.path ?: "model_index.json",
                )
                reqs += CompanionRequirement(
                    key = "vae",
                    displayName = "VAE Decoder (vae/*.safetensors)",
                    expectedFileName = remoteVae?.path ?: "vae/diffusion_pytorch_model.safetensors",
                    required = isModularBundle,
                    isPresent = vaeFile != null,
                    resolvedPath = vaePath,
                    remoteDownloadUrl = remoteVae?.downloadUrl,
                    remoteSizeBytes = remoteVae?.sizeBytes ?: 0L,
                    targetRelativePath = remoteVae?.path ?: "vae/diffusion_pytorch_model.safetensors",
                )
                reqs += CompanionRequirement(
                    key = "text_encoder",
                    displayName = "Text Encoder (CLIP / T5)",
                    expectedFileName = remoteEnc?.path ?: "text_encoder/model.safetensors",
                    required = isModularBundle,
                    isPresent = textEncFile != null,
                    resolvedPath = textEncoderPath,
                    remoteDownloadUrl = remoteEnc?.downloadUrl,
                    remoteSizeBytes = remoteEnc?.sizeBytes ?: 0L,
                    targetRelativePath = remoteEnc?.path ?: "text_encoder/model.safetensors",
                )
                reqs += CompanionRequirement(
                    key = "tokenizer",
                    displayName = "Diffusion Tokenizer (tokenizer.json / vocab.json)",
                    expectedFileName = remoteTok?.path ?: "tokenizer/tokenizer.json",
                    required = isModularBundle,
                    isPresent = tokFile != null,
                    resolvedPath = tokenizerPath,
                    remoteDownloadUrl = remoteTok?.downloadUrl,
                    remoteSizeBytes = remoteTok?.sizeBytes ?: 0L,
                    targetRelativePath = remoteTok?.path ?: "tokenizer/tokenizer.json",
                )
            }

            category == ModelCategory.IMAGE_DETECTION ||
                category == ModelCategory.IMAGE_UPSCALING ||
                category == ModelCategory.DEPTH_ESTIMATION -> {
                val cfg = findLocalInBundle(bundleDir, "config.json", "$stem.config.json")
                val preproc = findLocalInBundle(bundleDir, "preprocessor_config.json")
                configPath = cfg?.absolutePath
                val remoteCfg = findRemote({ it.fileName.equals("config.json", ignoreCase = true) })
                val remotePreproc = findRemote({ it.fileName.equals("preprocessor_config.json", ignoreCase = true) })

                reqs += CompanionRequirement(
                    key = "config",
                    displayName = "Model Config (config.json)",
                    expectedFileName = "config.json",
                    required = true,
                    isPresent = cfg != null,
                    resolvedPath = configPath,
                    remoteDownloadUrl = remoteCfg?.downloadUrl ?: if (model.repoId.contains('/')) inferFallbackUrl(model, "config.json") else null,
                    remoteSizeBytes = remoteCfg?.sizeBytes ?: 0L,
                    targetRelativePath = "config.json",
                )
                reqs += CompanionRequirement(
                    key = "preprocessor_config",
                    displayName = "Preprocessor Config (preprocessor_config.json)",
                    expectedFileName = "preprocessor_config.json",
                    required = false,
                    isPresent = preproc != null,
                    resolvedPath = preproc?.absolutePath,
                    remoteDownloadUrl = remotePreproc?.downloadUrl ?: if (model.repoId.contains('/')) inferFallbackUrl(model, "preprocessor_config.json") else null,
                    remoteSizeBytes = remotePreproc?.sizeBytes ?: 0L,
                    targetRelativePath = "preprocessor_config.json",
                )
            }

            else -> {
                // LLM / Summary / Embeddings / Translation (GGUF, ONNX, Safetensors)
                if (format == ModelFormat.GGUF) {
                    val splitMatch = Regex("-(\\d{5})-of-(\\d{5})\\.gguf$", RegexOption.IGNORE_CASE).find(file.name)
                    if (splitMatch != null) {
                        val totalShards = splitMatch.groupValues[2].toIntOrNull() ?: 0
                        val prefix = file.name.substring(0, splitMatch.range.first)
                        for (idx in 1..totalShards) {
                            val shardName = String.format(Locale.US, "%s-%05d-of-%05d.gguf", prefix, idx, totalShards)
                            val shardFile = File(bundleDir, shardName)
                            val remoteShard = findRemote({ it.fileName.equals(shardName, ignoreCase = true) })
                            reqs += CompanionRequirement(
                                key = "split_shard_$idx",
                                displayName = "Split Shard $idx of $totalShards",
                                expectedFileName = shardName,
                                required = true,
                                isPresent = shardFile.exists() && shardFile.isFile && shardFile.length() > 16L,
                                resolvedPath = shardFile.takeIf { it.exists() }?.absolutePath,
                                remoteDownloadUrl = remoteShard?.downloadUrl,
                                remoteSizeBytes = remoteShard?.sizeBytes ?: 0L,
                                targetRelativePath = shardName,
                            )
                        }
                    }

                    val tok = findLocalInBundle(bundleDir, "tokenizer.json", "tokenizer.model")
                    val cfg = findLocalInBundle(bundleDir, "config.json")
                    tokenizerPath = tok?.absolutePath
                    configPath = cfg?.absolutePath
                    reqs += CompanionRequirement(
                        key = "tokenizer",
                        displayName = "External Tokenizer (optional for GGUF)",
                        expectedFileName = "tokenizer.json",
                        required = false,
                        isPresent = tok != null,
                        resolvedPath = tokenizerPath,
                        remoteDownloadUrl = findRemote({ it.fileName.equals("tokenizer.json", ignoreCase = true) })?.downloadUrl,
                    )
                    reqs += CompanionRequirement(
                        key = "config",
                        displayName = "Model Config (optional for GGUF)",
                        expectedFileName = "config.json",
                        required = false,
                        isPresent = cfg != null,
                        resolvedPath = configPath,
                        remoteDownloadUrl = findRemote({ it.fileName.equals("config.json", ignoreCase = true) })?.downloadUrl,
                    )
                } else if (format == ModelFormat.ONNX || format == ModelFormat.SAFETENSORS) {
                    val tok = findLocalInBundle(bundleDir, "tokenizer.json", "tokenizer.model", "vocab.json")
                    val cfg = findLocalInBundle(bundleDir, "config.json")
                    tokenizerPath = tok?.absolutePath
                    configPath = cfg?.absolutePath
                    reqs += CompanionRequirement(
                        key = "tokenizer",
                        displayName = "Tokenizer (tokenizer.json)",
                        expectedFileName = "tokenizer.json",
                        required = true,
                        isPresent = tok != null,
                        resolvedPath = tokenizerPath,
                        remoteDownloadUrl = findRemote({ it.fileName.equals("tokenizer.json", ignoreCase = true) })?.downloadUrl
                            ?: if (model.repoId.contains('/')) inferFallbackUrl(model, "tokenizer.json") else null,
                    )
                    reqs += CompanionRequirement(
                        key = "config",
                        displayName = "Model Config (config.json)",
                        expectedFileName = "config.json",
                        required = true,
                        isPresent = cfg != null,
                        resolvedPath = configPath,
                        remoteDownloadUrl = findRemote({ it.fileName.equals("config.json", ignoreCase = true) })?.downloadUrl
                            ?: if (model.repoId.contains('/')) inferFallbackUrl(model, "config.json") else null,
                    )
                }
            }
        }

        val missingRequired = reqs.filter { it.required && !it.isPresent }
        val missingOptional = reqs.filter { !it.required && !it.isPresent }
        val statusKind = when {
            missingRequired.isNotEmpty() -> CompanionStatusKind.MISSING_REQUIRED
            missingOptional.isNotEmpty() -> CompanionStatusKind.MISSING_OPTIONAL
            else -> CompanionStatusKind.READY
        }

        val summary = when (statusKind) {
            CompanionStatusKind.MISSING_REQUIRED -> buildString {
                append("Missing required companion file")
                if (missingRequired.size > 1) append("s")
                append(" for ${category.displayName} (${format.label}): ")
                append(missingRequired.joinToString(", ") { it.expectedFileName })
            }
            CompanionStatusKind.MISSING_OPTIONAL ->
                "${category.displayName} (${format.label}) ready (${reqs.count { it.isPresent }} bundled; optional configs skipped)."
            CompanionStatusKind.READY ->
                "${category.displayName} (${format.label}) bundle verified — all companions present."
            CompanionStatusKind.INVALID_FILE ->
                "Invalid or missing primary weight file: ${model.fileName}"
        }

        val effectiveBundleRoot = if (category == ModelCategory.IMAGE_GENERATION) {
            resolveDiffusionBundleRoot(file, bundleDir)
        } else bundleDir

        return CompanionPreflightReport(
            model = model,
            detectedFormat = format,
            detectedCategory = category,
            statusKind = statusKind,
            bundleDir = effectiveBundleRoot,
            requirements = reqs,
            missingRequired = missingRequired,
            missingOptional = missingOptional,
            companionPath = companionPath,
            configPath = configPath,
            tokensPath = tokensPath,
            tokenizerPath = tokenizerPath,
            vaePath = vaePath,
            textEncoderPath = textEncoderPath,
            espeakDataDir = espeakDir?.absolutePath,
            summaryMessage = summary,
        )
    }

    /**
     * Plans all companion downloads that belong inside the SAME bundle directory as `primaryFile`.
     */
    fun planBundleCompanions(
        primaryFile: HubModelFile,
        repoBundleFiles: List<HubModelFile>,
        bundleDirName: String,
    ): List<HubModelFile> {
        val hint = ModelMetadataParser.classifyByHint(
            fileName = primaryFile.fileName,
            combinedHint = "${primaryFile.repoId} ${primaryFile.path} ${primaryFile.fileName}",
        )
        val primaryFolder = if ('/' in primaryFile.path) primaryFile.path.substringBeforeLast('/') else ""
        val primaryStem = stripModelExtension(primaryFile.fileName)
        val results = LinkedHashMap<String, HubModelFile>()

        fun enqueueCompanion(candidate: HubModelFile, relativePath: String = candidate.fileName) {
            val key = "${bundleDirName}::$relativePath"
            if (key in results) return
            results[key] = candidate.copy(
                isCompanion = true,
                targetBundleDirName = bundleDirName,
                targetRelativePath = relativePath,
            )
        }

        val sameFolderFiles = repoBundleFiles.filter { f ->
            if (f.path == primaryFile.path) return@filter false
            val fFolder = if ('/' in f.path) f.path.substringBeforeLast('/') else ""
            fFolder == primaryFolder
        }

        // 1. GGUF VLM mmproj projector
        if (hint.category == ModelCategory.VISION_VLM && !primaryFile.fileName.contains("mmproj", ignoreCase = true)) {
            repoBundleFiles.filter { f ->
                f.fileName.contains("mmproj", ignoreCase = true) &&
                    f.fileName.endsWith(".gguf", ignoreCase = true)
            }.sortedWith(
                compareBy<HubModelFile>(
                    { !it.fileName.contains("q8_0", ignoreCase = true) },
                    { !it.fileName.contains("f16", ignoreCase = true) },
                    { it.sizeBytes.takeIf { s -> s > 0L } ?: Long.MAX_VALUE },
                ),
            ).firstOrNull()?.let { proj ->
                enqueueCompanion(proj, proj.fileName)
            }
        }

        // 2. GGUF split shards (-00001-of-0000N.gguf)
        val splitMatch = Regex("-(\\d{5})-of-(\\d{5})\\.gguf$", RegexOption.IGNORE_CASE).find(primaryFile.fileName)
        if (splitMatch != null) {
            val prefix = primaryFile.fileName.substring(0, splitMatch.range.first)
            sameFolderFiles.filter { f ->
                f.fileName.startsWith(prefix, ignoreCase = true) && f.fileName.endsWith(".gguf", ignoreCase = true)
            }.forEach { shard -> enqueueCompanion(shard, shard.fileName) }
        }

        // 3. Same-folder configs/tokens/vocab (.onnx.json, tokens.txt, config.json, tokenizer.json, model_index.json)
        sameFolderFiles.filter { f ->
            val lower = f.fileName.lowercase(Locale.US)
            lower == "${primaryFile.fileName.lowercase(Locale.US)}.json" ||
                lower == "${primaryStem.lowercase(Locale.US)}.json" ||
                lower == "tokens.txt" ||
                lower.endsWith("tokens.txt") ||
                lower == "config.json" ||
                lower == "generation_config.json" ||
                lower == "preprocessor_config.json" ||
                lower == "feature_extractor_config.json" ||
                lower == "scheduler_config.json" ||
                lower == "tokenizer.json" ||
                lower == "tokenizer_config.json" ||
                lower == "tokenizer.model" ||
                lower == "vocab.json" ||
                lower == "merges.txt" ||
                lower == "model_index.json" ||
                lower == "voices.bin" ||
                lower == "voices.npz" ||
                lower.endsWith(".pt") ||
                lower.endsWith(".npz") ||
                lower.endsWith(".npy") ||
                lower.endsWith(".fst") ||
                lower.endsWith(".lexicon") ||
                lower.contains("phoneme")
        }.forEach { cfg ->
            enqueueCompanion(cfg, cfg.fileName)
        }

        // 4. Encoder/decoder paired ONNX ASR weights in same folder
        if (hint.category == ModelCategory.SPEECH_TO_TEXT && primaryFile.fileName.contains("encoder", ignoreCase = true)) {
            sameFolderFiles.firstOrNull { f ->
                f.fileName.contains("decoder", ignoreCase = true) && f.fileName.endsWith(".onnx", ignoreCase = true)
            }?.let { dec -> enqueueCompanion(dec, dec.fileName) }
        }

        // 5. Image / Video Diffusion modular components (vae/, text_encoder/, tokenizer/, model_index.json)
        if (hint.category == ModelCategory.IMAGE_GENERATION ||
            primaryFile.fileName.endsWith(".safetensors", ignoreCase = true)
        ) {
            repoBundleFiles.filter { f ->
                if (f.path == primaryFile.path) return@filter false
                val lowerPath = f.path.lowercase(Locale.US)
                val topSeg = lowerPath.substringBefore('/', "")
                topSeg in COMPONENT_FOLDER_PREFIXES ||
                    lowerPath == "model_index.json" ||
                    lowerPath == "config.json" ||
                    (isWeightFile(f.fileName) && (
                        lowerPath.contains("vae") ||
                            lowerPath.contains("taesd") ||
                            lowerPath.contains("clip") ||
                            lowerPath.contains("t5")
                        ))
            }.forEach { comp ->
                val rel = if ('/' in comp.path) comp.path else comp.fileName
                enqueueCompanion(comp, rel)
            }
        }

        // 6. espeak-ng-data directory files for Kokoro / VITS if present in repo
        repoBundleFiles.filter { f ->
            f.path.lowercase(Locale.US).contains("espeak-ng-data/")
        }.take(24).forEach { esp ->
            val rel = "espeak-ng-data/" + esp.path.substringAfter("espeak-ng-data/")
            enqueueCompanion(esp, rel)
        }

        return results.values.toList()
    }

    /**
     * Resolves downloadable `HubModelFile` tasks for every missing required companion
     * in a `CompanionPreflightReport`, targeting `report.bundleDir.name`.
     */
    fun buildDownloadRequestsForMissing(
        report: CompanionPreflightReport,
        repoBundleFiles: List<HubModelFile> = emptyList(),
    ): List<HubModelFile> {
        val model = report.model
        val bundleDirName = report.bundleDir.name
        val repoFiles = repoBundleFiles.filter { it.repoId.equals(model.repoId, ignoreCase = true) }
        val result = mutableListOf<HubModelFile>()

        for (req in report.missingRequired) {
            val matchedFromRepo = when (req.key) {
                "mmproj" -> repoFiles.firstOrNull {
                    it.fileName.contains("mmproj", ignoreCase = true) && it.fileName.endsWith(".gguf", ignoreCase = true)
                }
                "tts_config" -> repoFiles.firstOrNull {
                    it.fileName.equals("${model.fileName}.json", ignoreCase = true) ||
                        it.fileName.equals(req.expectedFileName, ignoreCase = true) ||
                        it.fileName.equals("config.json", ignoreCase = true)
                }
                "tokens" -> repoFiles.firstOrNull {
                    it.fileName.equals("tokens.txt", ignoreCase = true) ||
                        it.fileName.endsWith("tokens.txt", ignoreCase = true) ||
                        it.fileName.equals("tokenizer.json", ignoreCase = true)
                }
                "vae" -> repoFiles.firstOrNull {
                    it.path.lowercase(Locale.US).startsWith("vae/") && isWeightFile(it.fileName) ||
                        it.fileName.lowercase(Locale.US).contains("vae") && isWeightFile(it.fileName)
                }
                "text_encoder" -> repoFiles.firstOrNull {
                    it.path.lowercase(Locale.US).startsWith("text_encoder/") && isWeightFile(it.fileName) ||
                        (it.fileName.lowercase(Locale.US).contains("clip") || it.fileName.lowercase(Locale.US).contains("t5")) && isWeightFile(it.fileName)
                }
                "tokenizer" -> repoFiles.firstOrNull {
                    it.path.lowercase(Locale.US).endsWith("tokenizer.json") ||
                        it.fileName.equals("vocab.json", ignoreCase = true)
                }
                else -> repoFiles.firstOrNull {
                    it.path.equals(req.targetRelativePath, ignoreCase = true) ||
                        it.fileName.equals(req.expectedFileName, ignoreCase = true)
                }
            }

            val downloadUrl = matchedFromRepo?.downloadUrl
                ?.takeIf { it.isNotBlank() }
                ?: req.remoteDownloadUrl
                ?.takeIf { it.isNotBlank() }
                ?: "https://huggingface.co/${model.repoId}/resolve/main/${req.targetRelativePath}?download=true"

            val rel = if ('/' in req.targetRelativePath && matchedFromRepo != null && '/' in matchedFromRepo.path) {
                matchedFromRepo.path
            } else {
                req.targetRelativePath.ifBlank { matchedFromRepo?.fileName ?: req.expectedFileName }
            }

            result += HubModelFile(
                repoId = model.repoId,
                path = rel,
                fileName = rel.substringAfterLast('/'),
                sizeBytes = matchedFromRepo?.sizeBytes ?: req.remoteSizeBytes,
                sha256Oid = matchedFromRepo?.sha256Oid,
                quantLabel = if (isWeightFile(req.expectedFileName)) "WEIGHT" else "CONFIG",
                downloadUrl = downloadUrl,
                isCompanion = true,
                targetBundleDirName = bundleDirName,
                targetRelativePath = rel,
            )
        }
        return result
    }

    private fun resolveEffectiveCategory(
        model: InstalledModelEntity,
        parsedCat: ModelCategory,
        format: ModelFormat,
    ): ModelCategory {
        val stored = runCatching { ModelCategory.valueOf(model.modelCategory) }.getOrNull()
        return when {
            parsedCat != ModelCategory.TEXT_GENERATION -> parsedCat
            stored != null && stored != ModelCategory.TEXT_GENERATION -> stored
            format == ModelFormat.ONNX -> ModelCategory.TEXT_TO_SPEECH
            else -> parsedCat
        }
    }

    private fun resolveDiffusionBundleRoot(file: File, immediateParent: File): File {
        val parentName = immediateParent.name.lowercase(Locale.US)
        return if (parentName == "unet" || parentName == "transformer") {
            immediateParent.parentFile ?: immediateParent
        } else {
            immediateParent
        }
    }

    private fun findLocalInBundle(bundleDir: File, vararg names: String): File? {
        for (name in names) {
            val f = File(bundleDir, name)
            if (!f.exists() || !f.isFile || f.length() <= 0L) continue
            if (f.extension.equals("json", ignoreCase = true) && !isValidJsonFile(f)) continue
            return f
        }
        return null
    }

    private fun isValidJsonFile(file: File): Boolean = runCatching {
        if (!file.exists() || !file.isFile || file.length() < 2L) return false
        val raw = file.readText().trim()
        if (raw.isEmpty()) return false
        val first = raw.first()
        val last = raw.last()
        (first == '{' && last == '}') || (first == '[' && last == ']')
    }.getOrDefault(false)

    private fun findDiffusionFile(rootDir: File, vararg relativePaths: String): File? {
        for (rel in relativePaths) {
            val f = File(rootDir, rel)
            if (f.exists() && f.isFile && f.length() > 0L) return f
        }
        return null
    }

    private fun findDiffusionComponentWeight(rootDir: File, keywords: List<String>): File? {
        for (kw in keywords) {
            val subDir = File(rootDir, kw)
            if (subDir.exists() && subDir.isDirectory) {
                val inner = subDir.listFiles()?.firstOrNull { f ->
                    f.isFile && f.length() > 0L && isWeightFile(f.name)
                }
                if (inner != null) return inner
            }
        }
        return rootDir.listFiles()?.firstOrNull { f ->
            f.isFile && f.length() > 0L && isWeightFile(f.name) &&
                keywords.any { kw -> f.name.contains(kw, ignoreCase = true) }
        }
    }

    private fun inferFallbackUrl(
        model: InstalledModelEntity,
        siblingName: String,
        appendExt: String? = null,
    ): String {
        val baseUrl = "https://huggingface.co/${model.repoId}/resolve/main/${model.fileName}?download=true"
        return if (appendExt != null) {
            ModelDownloadManager.buildCompanionUrl(baseUrl, appendExtension = appendExt)
        } else {
            ModelDownloadManager.buildCompanionUrl(baseUrl, siblingFile = siblingName)
        }
    }

    private fun isWeightFile(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".safetensors") ||
            lower.endsWith(".gguf") ||
            lower.endsWith(".onnx") ||
            lower.endsWith(".bin") ||
            lower.endsWith(".tflite")
    }

    private fun stripModelExtension(fileName: String): String {
        val idx = fileName.lastIndexOf('.')
        return if (idx > 0) fileName.substring(0, idx) else fileName
    }
}
