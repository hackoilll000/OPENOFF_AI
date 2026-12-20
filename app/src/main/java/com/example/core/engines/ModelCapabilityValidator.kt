package com.example.core.engines

import com.example.core.nativebridge.NativeCapabilities
import com.example.core.nativebridge.NativeEngineBridge
import com.example.data.hub.GgufHeaderParser
import com.example.domain.model.GgufModelRole
import com.example.domain.model.ModelCategory
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Validates model file extension, magic header, architecture metadata, and native backend
 * availability before loading into any runtime.
 * Prevents llama.cpp from mistakenly loading Stable Diffusion, Whisper, or ONNX weights,
 * and blocks corrupt/placeholder files from entering diffusion or LLM pipelines.
 */
object ModelCapabilityValidator {

    private const val GGUF_MAGIC_LE = 0x46554747 // "GGUF"
    private const val TFLITE_MAGIC_LE = 0x334C4654 // "TFL3" at byte offset 4
    private const val MIN_MODEL_BYTES = 1024L

    data class ValidationResult(
        val isValid: Boolean,
        val errorMessage: String? = null,
        val recommendedEngine: String? = null,
        val detectedArchitecture: String? = null,
        val backendCompiled: Boolean = true,
    )

    fun hasGgufMagic(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 4L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(4)
                raf.readFully(head)
                ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).int == GGUF_MAGIC_LE
            }
        }.getOrDefault(false)
    }

    fun hasTfliteMagic(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 8L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(8)
                raf.readFully(head)
                ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int == TFLITE_MAGIC_LE
            }
        }.getOrDefault(false)
    }

    fun validate(
        file: File,
        targetCategory: ModelCategory,
        nativeCaps: NativeCapabilities = NativeEngineBridge.capabilities(),
    ): ValidationResult {
        if (!file.exists() || !file.isFile) {
            return ValidationResult(
                isValid = false,
                errorMessage = "Model file does not exist on disk: ${file.name}",
            )
        }
        if (file.length() < MIN_MODEL_BYTES) {
            return ValidationResult(
                isValid = false,
                errorMessage = "Model file is corrupt or incomplete (${file.length()} bytes). Please re-download from Hub.",
            )
        }

        val nameLower = file.name.lowercase()
        val extension = file.extension.lowercase()

        return when (targetCategory) {
            ModelCategory.IMAGE_GENERATION -> {
                if (extension !in setOf("gguf", "safetensors", "ckpt", "onnx")) {
                    return ValidationResult(
                        isValid = false,
                        errorMessage = "Unsupported image generation format (.$extension). Expected .gguf, .safetensors, .ckpt, or .onnx.",
                    )
                }
                var arch: String? = null
                if (extension == "gguf") {
                    if (!hasGgufMagic(file)) {
                        return ValidationResult(
                            isValid = false,
                            errorMessage = "${file.name} is not a valid GGUF file (missing GGUF magic header). Re-download a real diffusion model.",
                        )
                    }
                    val inspect = GgufHeaderParser.inspectForSmartRoute(
                        file = file,
                        validateTensors = false,
                    )
                    arch = inspect.metadata?.architecture?.takeIf { it.isNotBlank() && it != "unknown" }
                    val isTextOnlyLlm = inspect.role == GgufModelRole.TEXT_LLM &&
                        arch != null &&
                        arch.lowercase() !in setOf("sd", "sdxl", "sd3", "flux", "diffusion", "wan", "ltx") &&
                        !nameLower.contains("sd") &&
                        !nameLower.contains("diffusion") &&
                        !nameLower.contains("flux")
                    if (isTextOnlyLlm) {
                        return ValidationResult(
                            isValid = false,
                            errorMessage = "${file.name} is a text LLM (architecture: $arch), not an image diffusion model. Use it in Chat instead.",
                            recommendedEngine = "llama.cpp",
                            detectedArchitecture = arch,
                        )
                    }
                }
                if (!nativeCaps.hasStableDiffusion && extension != "onnx") {
                    return ValidationResult(
                        isValid = false,
                        errorMessage = "Native stable-diffusion.cpp backend is not compiled in this APK (NATIVE_CORE_ENABLED=${com.example.BuildConfig.NATIVE_CORE_ENABLED}). " +
                            "Build with -PenableNativeBuild=true and vendored stable-diffusion.cpp to run offline image/video diffusion.",
                        recommendedEngine = "stable-diffusion.cpp",
                        detectedArchitecture = arch,
                        backendCompiled = false,
                    )
                }
                ValidationResult(
                    isValid = true,
                    recommendedEngine = if (extension == "onnx") "ONNX Runtime" else "stable-diffusion.cpp",
                    detectedArchitecture = arch,
                    backendCompiled = if (extension == "onnx") true else nativeCaps.hasStableDiffusion,
                )
            }

            ModelCategory.IMAGE_UPSCALING, ModelCategory.DEPTH_ESTIMATION, ModelCategory.IMAGE_DETECTION -> {
                when (extension) {
                    "onnx" -> ValidationResult(true, recommendedEngine = "ONNX Runtime")
                    "tflite", "litertlm" -> {
                        if (!hasTfliteMagic(file)) {
                            ValidationResult(
                                isValid = false,
                                errorMessage = "${file.name} is not a valid TFLite flatbuffer (missing TFL3 header).",
                                recommendedEngine = "TensorFlow Lite",
                            )
                        } else {
                            ValidationResult(true, recommendedEngine = "TensorFlow Lite")
                        }
                    }
                    "param" -> ValidationResult(true, recommendedEngine = "NCNN")
                    "bin" -> ValidationResult(true, recommendedEngine = "ONNX / NCNN")
                    else -> ValidationResult(
                        isValid = false,
                        errorMessage = "Unsupported vision utility format (.$extension). Expected .onnx, .tflite, or .param.",
                    )
                }
            }

            ModelCategory.SPEECH_TO_TEXT -> {
                when (extension) {
                    "onnx" -> ValidationResult(true, recommendedEngine = "ONNX Runtime STT")
                    "gguf" -> {
                        if (!hasGgufMagic(file)) {
                            return ValidationResult(
                                isValid = false,
                                errorMessage = "${file.name} is not a valid GGUF Whisper file (missing GGUF header).",
                            )
                        }
                        if (!nativeCaps.hasWhisper) {
                            return ValidationResult(
                                isValid = false,
                                errorMessage = "Native whisper.cpp decoder is not compiled in this APK. Use an .onnx ASR model or enable System Default STT.",
                                recommendedEngine = "whisper.cpp",
                                backendCompiled = false,
                            )
                        }
                        ValidationResult(true, recommendedEngine = "whisper.cpp")
                    }
                    "bin" -> {
                        if (!nativeCaps.hasWhisper) {
                            return ValidationResult(
                                isValid = false,
                                errorMessage = "Native whisper.cpp decoder is not compiled in this APK for ${file.name}. Use an .onnx ASR model or enable System Default STT.",
                                recommendedEngine = "whisper.cpp",
                                backendCompiled = false,
                            )
                        }
                        ValidationResult(true, recommendedEngine = "whisper.cpp")
                    }
                    else -> ValidationResult(
                        isValid = false,
                        errorMessage = "Invalid ASR model format (.$extension). Expected .onnx, .bin, or .gguf Whisper weights.",
                    )
                }
            }

            ModelCategory.TEXT_TO_SPEECH -> {
                if (extension == "onnx") {
                    ValidationResult(true, recommendedEngine = "ONNX Runtime TTS")
                } else if (extension == "gguf") {
                    ValidationResult(
                        isValid = false,
                        errorMessage = "${file.name} is a .gguf file. The bundled ONNX Runtime TTS engine requires Piper/Kokoro .onnx weights plus companion JSON config.",
                        recommendedEngine = "llama.cpp (OuteTTS/audio)",
                    )
                } else {
                    ValidationResult(
                        isValid = false,
                        errorMessage = "Invalid TTS model format (.$extension). Expected .onnx (Piper/Kokoro) with companion .onnx.json or config.json.",
                    )
                }
            }

            ModelCategory.TEXT_TO_AUDIO_MUSIC -> {
                if (extension == "onnx") {
                    ValidationResult(true, recommendedEngine = "ONNX Runtime Audio")
                } else {
                    ValidationResult(
                        isValid = false,
                        errorMessage = "Invalid audio/music model format (.$extension). Expected .onnx.",
                    )
                }
            }

            ModelCategory.TRANSLATION -> {
                if (extension == "onnx") {
                    ValidationResult(true, recommendedEngine = "ONNX Runtime")
                } else if (extension == "gguf" && hasGgufMagic(file)) {
                    ValidationResult(true, recommendedEngine = "llama.cpp")
                } else {
                    ValidationResult(
                        isValid = false,
                        errorMessage = "Invalid translation model format (.$extension). Expected .onnx or valid .gguf.",
                    )
                }
            }

            ModelCategory.TEXT_EMBEDDINGS -> {
                if (extension == "onnx") {
                    ValidationResult(true, recommendedEngine = "ONNX Runtime")
                } else if (extension == "gguf" && hasGgufMagic(file)) {
                    ValidationResult(true, recommendedEngine = "llama.cpp")
                } else {
                    ValidationResult(
                        isValid = false,
                        errorMessage = "Invalid embedding model format (.$extension). Expected .onnx or valid .gguf.",
                    )
                }
            }

            ModelCategory.TEXT_GENERATION, ModelCategory.SUMMARIZATION, ModelCategory.VISION_VLM -> {
                if (extension != "gguf") {
                    return ValidationResult(
                        isValid = false,
                        errorMessage = "Invalid text/vision LLM format (.$extension). llama.cpp requires a valid .gguf model.",
                        recommendedEngine = "llama.cpp",
                    )
                }
                if (!hasGgufMagic(file)) {
                    return ValidationResult(
                        isValid = false,
                        errorMessage = "${file.name} is corrupt or not a GGUF file (missing GGUF magic header).",
                        recommendedEngine = "llama.cpp",
                    )
                }
                val inspect = GgufHeaderParser.inspectForSmartRoute(
                    file = file,
                    validateTensors = false,
                )
                if (inspect.role == GgufModelRole.IMAGE_DIFFUSION) {
                    return ValidationResult(
                        isValid = false,
                        errorMessage = "${file.name} is a diffusion/image model, not a text LLM. Route it to Studio instead of llama.cpp.",
                        recommendedEngine = "stable-diffusion.cpp",
                        detectedArchitecture = inspect.metadata?.architecture,
                    )
                }
                ValidationResult(
                    isValid = true,
                    recommendedEngine = "llama.cpp",
                    detectedArchitecture = inspect.metadata?.architecture,
                )
            }
        }
    }
}
