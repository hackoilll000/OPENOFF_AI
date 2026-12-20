package com.example.data.hub

import com.example.core.security.NetworkWhitelistInterceptor
import com.example.data.hub.dto.HfModelSummaryDto
import com.example.data.hub.dto.HfTreeFileDto
import com.example.domain.model.GgufMetadata
import com.squareup.moshi.Moshi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

interface HuggingFaceApi {
    @GET("api/models")
    suspend fun searchModels(
        @Query("search") search: String? = null,
        @Query("filter") filter: String? = null,
        @Query("sort") sort: String = "downloads",
        @Query("direction") direction: Int = -1,
        @Query("limit") limit: Int = 25,
        @Header("Authorization") auth: String? = null,
    ): List<HfModelSummaryDto>

    @GET("api/models/{repoId}")
    suspend fun getModelInfo(
        @Path(value = "repoId", encoded = true) repoId: String,
        @Header("Authorization") auth: String? = null,
    ): HfModelSummaryDto

    @GET("api/models/{repoId}/tree/{revision}")
    suspend fun getRepoTree(
        @Path(value = "repoId", encoded = true) repoId: String,
        @Path(value = "revision") revision: String = "main",
        @Query("recursive") recursive: Boolean = true,
        @Header("Authorization") auth: String? = null,
    ): List<HfTreeFileDto>
}

data class HubModelFile(
    val repoId: String,
    val path: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256Oid: String?,
    val quantLabel: String,
    val downloadUrl: String,
    val branch: String = "main",
    val inspectedMetadata: GgufMetadata? = null,
    val isCompanion: Boolean = false,
    val targetBundleDirName: String? = null,
    val targetRelativePath: String? = null,
)

class HuggingFaceRepository(
    private val tokenProvider: () -> String? = { null },
) {
    private val repoBundleCache = java.util.concurrent.ConcurrentHashMap<String, List<HubModelFile>>()
    private val whitelistInterceptor = NetworkWhitelistInterceptor()

    private val sharedConnectionPool = ConnectionPool(16, 5, TimeUnit.MINUTES)
    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 48
        maxRequestsPerHost = 16
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dispatcher(sharedDispatcher)
        .connectionPool(sharedConnectionPool)
        .addInterceptor(whitelistInterceptor)
        .addNetworkInterceptor(whitelistInterceptor)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    val downloadClient: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val moshi: Moshi = Moshi.Builder().build()

    private val api: HuggingFaceApi = Retrofit.Builder()
        .baseUrl("https://huggingface.co/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(HuggingFaceApi::class.java)

    private fun authHeader(): String? =
        tokenProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let { "Bearer $it" }

    suspend fun searchModels(
        query: String,
        categoryFilter: String,
        limit: Int = 25,
    ): Result<List<HfModelSummaryDto>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanedQuery = extractRepoIdOrQuery(query)
            // Direct repo ID / URL lookup (e.g. "bartowski/Llama-3.2-1B-Instruct-GGUF")
            if (cleanedQuery.contains('/') && !cleanedQuery.contains(' ')) {
                val direct = runCatching { api.getModelInfo(cleanedQuery, authHeader()) }.getOrNull()
                if (direct != null) return@runCatching listOf(direct)
            }

            val tagFilter = when {
                (categoryFilter == "All" || categoryFilter == "Default") && cleanedQuery.isNotBlank() -> null
                categoryFilter == "LLM" -> "gguf"
                categoryFilter == "Code" -> "gguf"
                categoryFilter == "Vision" -> "image-text-to-text"
                categoryFilter == "Uncensored" -> "gguf"
                categoryFilter == "Audio" -> "automatic-speech-recognition"
                categoryFilter == "TTS" -> "text-to-speech"
                categoryFilter == "Image" -> "text-to-image"
                categoryFilter == "Video" -> "text-to-video"
                categoryFilter == "Embeddings" -> "feature-extraction"
                categoryFilter == "Translate" -> "translation"
                categoryFilter == "VisionAI" -> "depth-estimation"
                else -> "gguf"
            }
            val effectiveQuery = when {
                cleanedQuery.isNotBlank() -> cleanedQuery
                categoryFilter == "Code" -> "coder gguf"
                categoryFilter == "Uncensored" -> "abliterated gguf"
                categoryFilter == "Vision" -> "vl gguf"
                categoryFilter == "Audio" -> "whisper onnx gguf"
                categoryFilter == "TTS" -> "piper kokoro onnx"
                categoryFilter == "Image" -> "sd lcm gguf"
                categoryFilter == "Video" -> "ltx wan gguf"
                categoryFilter == "Embeddings" -> "bge minilm gguf onnx"
                categoryFilter == "Translate" -> "nllb opus-mt onnx"
                categoryFilter == "VisionAI" -> "yolo depth-anything realesrgan onnx"
                else -> "qwen2.5 instruct gguf"
            }
            api.searchModels(
                search = effectiveQuery,
                filter = tagFilter,
                sort = "downloads",
                limit = limit,
                auth = authHeader(),
            )
        }
    }

    fun getCachedBundleFiles(repoId: String): List<HubModelFile>? = repoBundleCache[repoId]

    suspend fun listRepoBundleFiles(repoId: String): Result<List<HubModelFile>> = withContext(Dispatchers.IO) {
        repoBundleCache[repoId]?.let { return@withContext Result.success(it) }
        runCatching {
            val (branch, tree) = try {
                "main" to api.getRepoTree(repoId = repoId, revision = "main", recursive = true, auth = authHeader())
            } catch (e: HttpException) {
                when (e.code()) {
                    404 -> "master" to api.getRepoTree(repoId = repoId, revision = "master", recursive = true, auth = authHeader())
                    401, 403 -> throw IllegalStateException("This repo is gated or private (HTTP ${e.code()}). Add your free Hugging Face token in Monitor → Hugging Face Token.")
                    else -> throw e
                }
            }

            val mapped = tree.filter { entry ->
                if (entry.type != "file") return@filter false
                val lower = entry.path.lowercase(Locale.US)
                PRIMARY_WEIGHT_EXTENSIONS.any { lower.endsWith(it) } ||
                    COMPANION_EXTENSIONS.any { lower.endsWith(it) } ||
                    lower.endsWith("voices.bin") ||
                    lower.contains("espeak-ng-data/")
            }.map { entry ->
                val fileName = entry.path.substringAfterLast('/')
                val lower = entry.path.lowercase(Locale.US)
                val exactSize = entry.lfs?.size?.takeIf { it > 0L } ?: entry.size
                val encodedPath = entry.path.split('/').joinToString("/") { segment ->
                    URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
                }
                val isWeight = PRIMARY_WEIGHT_EXTENSIONS.any { lower.endsWith(it) }
                HubModelFile(
                    repoId = repoId,
                    path = entry.path,
                    fileName = fileName,
                    sizeBytes = exactSize,
                    sha256Oid = entry.lfs?.oid,
                    quantLabel = if (isWeight) GgufHeaderParser.inferQuantFromFilename(fileName) else "CONFIG",
                    downloadUrl = "https://huggingface.co/$repoId/resolve/$branch/$encodedPath?download=true",
                    branch = branch,
                    isCompanion = !isWeight,
                )
            }
            repoBundleCache[repoId] = mapped
            mapped
        }
    }

    suspend fun listDownloadableFiles(repoId: String): Result<List<HubModelFile>> = withContext(Dispatchers.IO) {
        listRepoBundleFiles(repoId).map { all ->
            all.filter { !it.isCompanion }.sortedWith(
                compareBy<HubModelFile> {
                    val lower = it.fileName.lowercase(Locale.US)
                    when {
                        lower.endsWith(".gguf") -> 0
                        lower.endsWith(".onnx") -> 1
                        lower.endsWith(".safetensors") -> 2
                        lower.endsWith(".task") || lower.endsWith(".tflite") || lower.endsWith(".pte") -> 3
                        else -> 4
                    }
                }.thenBy { if (it.sizeBytes > 0L) it.sizeBytes else Long.MAX_VALUE },
            )
        }
    }

    suspend fun listCompanionFilesFor(
        repoId: String,
        primaryFile: HubModelFile,
        bundleDirName: String,
    ): List<HubModelFile> = withContext(Dispatchers.IO) {
        val repoFiles = listRepoBundleFiles(repoId).getOrNull().orEmpty()
        if (repoFiles.isEmpty()) return@withContext emptyList()
        com.example.core.engines.CompanionDependencyManager.planBundleCompanions(
            primaryFile = primaryFile,
            repoBundleFiles = repoFiles,
            bundleDirName = bundleDirName,
        )
    }

    /**
     * Fetches the first 64 KB via HTTP Range to inspect GGUF metadata before downloading gigabytes.
     */
    suspend fun inspectRemoteGgufHeader(downloadUrl: String): Result<GgufMetadata> = withContext(Dispatchers.IO) {
        runCatching {
            val reqBuilder = Request.Builder()
                .url(downloadUrl)
                .header("Range", "bytes=0-65535")
                .header("Accept-Encoding", "identity")
            authHeader()?.let { reqBuilder.header("Authorization", it) }
            downloadClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw IllegalStateException("Gated or private model (HTTP ${resp.code}). Add a Hugging Face token in Monitor.")
                }
                if (!resp.isSuccessful && resp.code != 206) {
                    throw IllegalStateException("HTTP ${resp.code} while inspecting GGUF header")
                }
                val bytes = resp.body?.bytes() ?: throw IllegalStateException("Empty header response")
                GgufHeaderParser.parse(bytes) ?: throw IllegalStateException("Not a valid GGUF v2/v3 file header")
            }
        }
    }

    private fun extractRepoIdOrQuery(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("https://huggingface.co/", ignoreCase = true) ||
            trimmed.startsWith("http://huggingface.co/", ignoreCase = true)
        ) {
            val path = trimmed.substringAfter("huggingface.co/", "").substringBefore('?').trim('/')
            val parts = path.split('/').filter { it.isNotBlank() }
            if (parts.size >= 2) return "${parts[0]}/${parts[1]}"
        }
        return trimmed
    }

    fun clearBundleCache(repoId: String? = null) {
        if (repoId == null) repoBundleCache.clear() else repoBundleCache.remove(repoId)
    }

    companion object {
        val PRIMARY_WEIGHT_EXTENSIONS: List<String> = listOf(
            ".gguf",
            ".onnx",
            ".safetensors",
            ".bin",
            ".tflite",
            ".litertlm",
            ".task",
            ".pte",
            ".param",
        )

        val COMPANION_EXTENSIONS: List<String> = listOf(
            ".json",
            ".txt",
            ".vocab",
            ".model",
            ".tiktoken",
            ".spiece",
            ".merges",
            ".pt",
            ".npz",
            ".npy",
            ".yaml",
            ".yml",
            ".fst",
            ".lexicon",
        )

        /**
         * Estimates typical Q4_K_M / mobile-quantized download size directly from a
         * Hugging Face repo ID or tag so users immediately see ~400 MB, ~1 GB, ~4 GB, ~10 GB, etc.
         */
        fun estimateRepoSizeLabel(repoId: String, tags: List<String> = emptyList()): String {
            val s = "$repoId ${tags.joinToString(" ")}".lowercase()
            Regex("(\\d+(?:\\.\\d+)?)\\s*b(?![a-z0-9])").find(s)?.let { m ->
                val paramsB = m.groupValues[1].toDoubleOrNull()
                if (paramsB != null && paramsB > 0.0) {
                    // Typical Q4_K_M mobile GGUF ≈ 0.62 GB per billion params
                    val estGb = paramsB * 0.62
                    return when {
                        estGb < 0.95 -> "~${(estGb * 1024).toInt().coerceAtLeast(120)} MB"
                        estGb < 10.0 -> String.format(Locale.US, "~%.1f GB", estGb)
                        else -> String.format(Locale.US, "~%.0f GB", estGb)
                    }
                }
            }
            return when {
                "whisper" in s && "tiny" in s -> "~75 MB"
                "whisper" in s && "base" in s -> "~145 MB"
                "whisper" in s && "small" in s -> "~480 MB"
                "whisper" in s && "medium" in s -> "~1.5 GB"
                "whisper" in s && "large" in s -> "~3.0 GB"
                "kokoro" in s -> "~82 MB"
                "piper" in s -> "~65 MB"
                "sd-turbo" in s || "sd15" in s || "sd-1.5" in s || "lcm" in s -> "~1.7 GB"
                "sdxl" in s -> "~3.9 GB"
                "flux" in s -> "~6.5 GB"
                else -> "Check files"
            }
        }
    }
}
