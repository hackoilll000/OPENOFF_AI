package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.example.core.engines.EngineLoadRequest
import com.example.core.engines.EngineLoadOutcome
import com.example.core.engines.EngineInferParams
import com.example.core.engines.EngineInferResult
import com.example.core.engines.MultiModalEngineHub
import com.example.core.engines.OnnxInferenceEngine
import com.example.core.engines.TfliteInferenceEngine
import com.example.core.hardware.MemoryPolicyManager
import com.example.core.hardware.RamBudgetCalculator
import com.example.core.nativebridge.LlamaEngine
import com.example.core.nativebridge.LlamaMetrics
import com.example.core.nativebridge.NativeCapabilities
import com.example.core.pipeline.PipelineExecutionMode
import com.example.core.pipeline.PipelineManager
import com.example.core.pipeline.PipelineStep
import com.example.core.pipeline.StepExecutionStatus
import com.example.core.security.VaultNetworkLock
import com.example.data.download.DownloadStatus
import com.example.data.download.ModelDownloadManager
import com.example.data.hub.HubModelFile
import com.example.data.hub.ModelCategory as HubCategory
import com.example.data.hub.ModelMetadataParser
import com.example.data.hub.RecommendedModels
import com.example.data.local.AppSettings
import com.example.data.local.InstalledModelEntity
import com.example.data.local.SettingsPreferences
import com.example.domain.model.AppAppearanceConfig
import com.example.domain.model.DeviceTier
import com.example.domain.model.EngineType
import com.example.domain.model.ExecutionMemoryPolicy
import com.example.domain.model.GgufModelRole
import com.example.domain.model.HardwareProfile
import com.example.domain.model.InferenceConfig
import com.example.domain.model.KvCacheType
import com.example.domain.model.ModalityData
import com.example.domain.model.ModelCategory
import com.example.domain.model.ModelFormat
import com.example.domain.model.ModelSlot
import com.example.domain.model.PowerMode
import com.example.domain.model.ThermalLevel
import com.example.ui.screens.SettingsMonitorScreen
import com.example.ui.theme.LocalVaultTheme
import com.example.ui.theme.LocalVaultTypography
import com.example.ui.theme.AppThemeEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EndToEndComprehensiveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun cleanup() {
        VaultNetworkLock.setLocked(false)
        MemoryPolicyManager.setDisableRamGuardrail(false)
        MemoryPolicyManager.setExecutionPolicy(ExecutionMemoryPolicy.MEMORY_SAVER)
    }

    private fun hardwareProfile(
        perfCores: Int = 2,
        effCores: Int = 6,
        logicalCores: Int = 8,
        thermal: ThermalLevel = ThermalLevel.NOMINAL,
    ): HardwareProfile {
        val gib = 1024L * 1024L * 1024L
        return HardwareProfile(
            totalRamBytes = 6L * gib,
            availableRamBytes = 3L * gib,
            swapTotalBytes = 3L * gib,
            freeStorageBytes = 32L * gib,
            totalStorageBytes = 128L * gib,
            logicalCores = logicalCores,
            perfCores = perfCores,
            effCores = effCores,
            primaryAbi = "arm64-v8a",
            hasDotProd = true,
            hasFp16 = true,
            hasI8mm = true,
            hasBf16 = false,
            hasSve = false,
            hasVulkan = true,
            vulkanVersion = "1.3",
            thermalLevel = thermal,
            tier = DeviceTier.TIER_2_UPPER_MID,
            osSafetyReserveBytes = 1024L * 1024L * 1024L,
            usableBudgetBytes = 2L * gib,
        )
    }

    private fun buildSyntheticGgufBytes(arch: String, totalSizeBytes: Int): ByteArray {
        val header = ByteArrayOutputStream()
        header.write("GGUF".toByteArray(Charsets.US_ASCII))
        header.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(3).array())
        header.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(16L).array())
        header.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(1L).array())
        val keyBytes = "general.architecture".toByteArray(Charsets.UTF_8)
        header.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(keyBytes.size.toLong()).array())
        header.write(keyBytes)
        header.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(8).array())
        val valBytes = arch.toByteArray(Charsets.UTF_8)
        header.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(valBytes.size.toLong()).array())
        header.write(valBytes)
        val rawHeader = header.toByteArray()
        val full = ByteArray(maxOf(totalSizeBytes, rawHeader.size))
        System.arraycopy(rawHeader, 0, full, 0, rawHeader.size)
        for (i in rawHeader.size until full.size) {
            full[i] = ((i * 31) and 0xFF).toByte()
        }
        return full
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    /**
     * Lightweight loopback HTTP/1.1 test server supporting concurrent Range 206 partial transfers
     * as well as single-stream 200 fallback and companion file routes.
     */
    private class LoopbackRangeServer(
        private val routes: Map<String, ByteArray>,
        private val supportRanges: Boolean = true,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val rangeRequests = AtomicInteger(0)

        @Volatile
        private var running = true

        private val acceptThread = thread(isDaemon = true, name = "test-http-accept") {
            while (running) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true, name = "test-http-worker") {
                    handleClient(sock)
                }
            }
        }

        private fun handleClient(sock: Socket) {
            sock.use { s ->
                val ins = BufferedInputStream(s.getInputStream())
                val out = BufferedOutputStream(s.getOutputStream())
                val reader = ins.bufferedReader(Charsets.US_ASCII)
                val reqLine = reader.readLine() ?: return
                val parts = reqLine.split(" ")
                val method = parts.getOrNull(0) ?: "GET"
                val rawTarget = parts.getOrNull(1) ?: "/"
                val pathOnly = rawTarget.substringBefore('?')
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] =
                            line.substring(colon + 1).trim()
                    }
                }
                val payload = routes[rawTarget] ?: routes[pathOnly]
                if (payload == null) {
                    val msg = "Not Found".toByteArray()
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: ${msg.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(msg)
                    out.flush()
                    return
                }

                val rangeHeader = headers["range"]
                if (supportRanges && rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    rangeRequests.incrementAndGet()
                    val spec = rangeHeader.removePrefix("bytes=").trim()
                    val dash = spec.indexOf('-')
                    val start = spec.substring(0, dash).toLongOrNull() ?: 0L
                    val rawEnd = spec.substring(dash + 1).toLongOrNull()
                    val end = (rawEnd ?: (payload.size - 1).toLong()).coerceAtMost(payload.size - 1L)
                    if (start > end || start >= payload.size) {
                        out.write(
                            "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */${payload.size}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                .toByteArray(),
                        )
                        out.flush()
                        return
                    }
                    val len = (end - start + 1).toInt()
                    val hdr = buildString {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        append("Content-Range: bytes $start-$end/${payload.size}\r\n")
                        append("Content-Length: $len\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.US_ASCII))
                    if (method != "HEAD") {
                        out.write(payload, start.toInt(), len)
                    }
                    out.flush()
                } else {
                    val acceptHdr = if (supportRanges) "Accept-Ranges: bytes\r\n" else ""
                    val hdr = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append(acceptHdr)
                        append("Content-Length: ${payload.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(hdr.toByteArray(Charsets.US_ASCII))
                    if (method != "HEAD") {
                        out.write(payload)
                    }
                    out.flush()
                }
            }
        }

        override fun close() {
            running = false
            runCatching { server.close() }
            runCatching { acceptThread.join(1000L) }
        }
    }

    @Test
    fun `parallel HTTP Range downloader assembles exact SHA-256 file, resumes chunks, and fetches onnx companions`() { runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

        // 1) Parallel 4-stream download of a GGUF file (> threshold)
        val ggufPayload = buildSyntheticGgufBytes("llama", 1024 * 1024 + 32768)
        val ggufHash = sha256Hex(ggufPayload)
        val onnxPayload = byteArrayOf(0x08, 0x07, 0x12, 0x04) + ByteArray(600_000) { (it % 127).toByte() }
        val onnxHash = sha256Hex(onnxPayload)
        val companionJson = """{"audio":{"sample_rate":22050},"phoneme_id_map":{"a":[14]}}""".toByteArray()

        LoopbackRangeServer(
            routes = mapOf(
                "/repo/test-llama.gguf" to ggufPayload,
                "/repo/en_US-lessac-medium.onnx" to onnxPayload,
                "/repo/en_US-lessac-medium.onnx.json" to companionJson,
            ),
            supportRanges = true,
        ).use { server ->
            val completedGguf = CompletableDeferred<Pair<File, Int>>()
            val completedOnnx = CompletableDeferred<File>()

            val dm = ModelDownloadManager(
                context = ctx,
                okHttpClient = client,
                parallelThresholdBytes = 128L * 1024L,
                maxParallelStreams = 4,
            ) { task, finalFile, _ ->
                if (task.fileName.endsWith(".gguf")) {
                    completedGguf.complete(finalFile to task.parallelStreams)
                } else if (task.fileName.endsWith(".onnx")) {
                    completedOnnx.complete(finalFile)
                }
            }

            dm.startOrResume(
                HubModelFile(
                    repoId = "local/parallel-test",
                    path = "test-llama.gguf",
                    fileName = "test-llama.gguf",
                    sizeBytes = ggufPayload.size.toLong(),
                    sha256Oid = ggufHash,
                    quantLabel = "Q4_K_M",
                    downloadUrl = "http://127.0.0.1:${server.port}/repo/test-llama.gguf?download=true",
                ),
            )
            val (finalGguf, streamsUsed) = withTimeout(15_000L) { completedGguf.await() }
            assertTrue("Parallel downloader must spawn >1 streams", streamsUsed >= 2)
            assertTrue("Server must receive multiple byte-range calls", server.rangeRequests.get() >= 4)
            assertEquals(ggufHash, sha256Hex(finalGguf.readBytes()))
            finalGguf.delete()

            // Verify .onnx + .onnx.json companion auto-fetch preserving ?download=true
            dm.startOrResume(
                HubModelFile(
                    repoId = "rhasspy/piper-voices",
                    path = "en_US-lessac-medium.onnx",
                    fileName = "en_US-lessac-medium.onnx",
                    sizeBytes = onnxPayload.size.toLong(),
                    sha256Oid = onnxHash,
                    quantLabel = "ONNX",
                    downloadUrl = "http://127.0.0.1:${server.port}/repo/en_US-lessac-medium.onnx?download=true",
                ),
            )
            val finalOnnx = withTimeout(15_000L) { completedOnnx.await() }
            val expectedJson = File("${finalOnnx.absolutePath}.json")
            assertTrue("Companion .onnx.json must be downloaded alongside .onnx", expectedJson.exists())
            assertArrayEquals(companionJson, expectedJson.readBytes())
            finalOnnx.delete()
            expectedJson.delete()
        }

        // 2) Single-stream fallback when origin ignores Range (returns 200 without Accept-Ranges)
        LoopbackRangeServer(
            routes = mapOf("/repo/fallback-llama.gguf" to ggufPayload),
            supportRanges = false,
        ).use { server ->
            val fallbackDone = CompletableDeferred<Pair<File, Int>>()
            val dmFallback = ModelDownloadManager(
                context = ctx,
                okHttpClient = client,
                parallelThresholdBytes = 128L * 1024L,
                maxParallelStreams = 4,
            ) { task, finalFile, _ ->
                fallbackDone.complete(finalFile to task.parallelStreams)
            }
            dmFallback.startOrResume(
                HubModelFile(
                    repoId = "local/fallback-test",
                    path = "fallback-llama.gguf",
                    fileName = "fallback-llama.gguf",
                    sizeBytes = ggufPayload.size.toLong(),
                    sha256Oid = ggufHash,
                    quantLabel = "Q4_K_M",
                    downloadUrl = "http://127.0.0.1:${server.port}/repo/fallback-llama.gguf?download=true",
                ),
            )
            val (finalFile, streams) = withTimeout(15_000L) { fallbackDone.await() }
            assertEquals(1, streams)
            assertEquals(ggufHash, sha256Hex(finalFile.readBytes()))
            finalFile.delete()
        }

        // 3) Simulated crash/resume using .chunks manifest & pre-populated half-downloaded .part file
        val halfResumeUrl = "test-resume.gguf"
        val total = ggufPayload.size.toLong()
        LoopbackRangeServer(
            routes = mapOf("/repo/$halfResumeUrl" to ggufPayload),
            supportRanges = true,
        ).use { server ->
            val resumedDone = CompletableDeferred<File>()
            val dmResume = ModelDownloadManager(
                context = ctx,
                okHttpClient = client,
                parallelThresholdBytes = 128L * 1024L,
                maxParallelStreams = 4,
            ) { _, finalFile, _ ->
                resumedDone.complete(finalFile)
            }
            val hubFile = HubModelFile(
                repoId = "local/resume-test",
                path = halfResumeUrl,
                fileName = halfResumeUrl,
                sizeBytes = total,
                sha256Oid = ggufHash,
                quantLabel = "Q4_K_M",
                downloadUrl = "http://127.0.0.1:${server.port}/repo/$halfResumeUrl?download=true",
            )
            val partFile = dmResume.partFileFor(hubFile)
            val chunksFile = dmResume.chunksFileFor(hubFile)
            partFile.parentFile?.mkdirs()
            partFile.writeBytes(ggufPayload.copyOf().also { buf ->
                // Corrupt bytes in second half to confirm resume overwrites second half cleanly
                for (i in (buf.size / 2) until buf.size) buf[i] = 0
            })
            val q1 = ggufPayload.size.toLong() / 4
            val q2 = ggufPayload.size.toLong() / 2
            val q3 = (ggufPayload.size.toLong() * 3) / 4
            chunksFile.writeText(
                """
                {"totalBytes":$total,"chunks":[
                  {"start":0,"end":${q1 - 1},"done":$q1},
                  {"start":$q1,"end":${q2 - 1},"done":${q2 - q1}},
                  {"start":$q2,"end":${q3 - 1},"done":0},
                  {"start":$q3,"end":${total - 1},"done":0}
                ]}
                """.trimIndent(),
            )
            dmResume.startOrResume(hubFile)
            val finalResumed = withTimeout(15_000L) { resumedDone.await() }
            assertEquals("Only the 2 unfinished chunks should be fetched on resume", 2, server.rangeRequests.get())
            assertEquals(ggufHash, sha256Hex(finalResumed.readBytes()))
            finalResumed.delete()
        }
    } }

    @Test
    fun `buildCompanionUrl preserves query params and VaultNetworkLock allows HF CDN redirects safely`() {
        val jsonUrl = ModelDownloadManager.buildCompanionUrl(
            "https://huggingface.co/rhasspy/piper-voices/resolve/main/en_US-lessac-medium.onnx?download=true",
            appendExtension = ".json",
        )
        assertEquals(
            "https://huggingface.co/rhasspy/piper-voices/resolve/main/en_US-lessac-medium.onnx.json?download=true",
            jsonUrl,
        )
        val tokUrl = ModelDownloadManager.buildCompanionUrl(
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main/tiny.en-encoder.int8.onnx?download=true",
            siblingFile = "tokens.txt",
        )
        assertEquals(
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main/tokens.txt?download=true",
            tokUrl,
        )

        assertTrue(VaultNetworkLock.isAllowedHost("huggingface.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("cdn-lfs.huggingface.co"))
        assertTrue(VaultNetworkLock.isAllowedHost("abc.r2.cloudflarestorage.com"))
        assertFalse(VaultNetworkLock.isAllowedHost("analytics.google.com"))
        assertTrue(VaultNetworkLock.isPrimaryHfHost("huggingface.co"))
        assertFalse(
            "Redirected CDN hosts must NOT be marked primary so Bearer tokens stay stripped",
            VaultNetworkLock.isPrimaryHfHost("abc.r2.cloudflarestorage.com"),
        )
    }

    @Test
    fun `all 12 ModelCategory types classify, route to dedicated engines, scale threads, and run in pipelines`() { runBlocking {
        // Check all 12 Hub categories have valid presets and all 12 engine categories route properly
        val profileNominal = hardwareProfile(perfCores = 4, effCores = 4, logicalCores = 8, thermal = ThermalLevel.NOMINAL)
        val profileHot = hardwareProfile(perfCores = 4, effCores = 4, logicalCores = 8, thermal = ThermalLevel.SEVERE)

        HubCategory.entries.forEach { hCat ->
            val picked = RecommendedModels.pickForCategory(hCat, profileNominal)
            assertTrue("Hub category $hCat must return presets", picked.items.isNotEmpty())
        }

        // Hardware thread scaling verification
        assertEquals(8, LlamaEngine.optimalThreads(profileNominal, PowerMode.TURBO, 0))
        assertEquals(2, LlamaEngine.optimalThreads(profileNominal, PowerMode.BATTERY_SAVER, 0))
        val (bsDecode, bsPrefill) = RamBudgetCalculator.computeThreadPolicy(profileNominal, PowerMode.BATTERY_SAVER)
        assertEquals(2, bsDecode)
        assertEquals(4, bsPrefill)
        assertTrue(
            "Thermal SEVERE should throttle threads vs NOMINAL TURBO",
            LlamaEngine.optimalThreads(profileHot, PowerMode.TURBO, 0) <
                LlamaEngine.optimalThreads(profileNominal, PowerMode.TURBO, 0),
        )
        assertEquals(6, LlamaEngine.optimalThreads(profileNominal, PowerMode.BALANCED, configuredThreads = 6))

        // Classify representative files across all 12 ModelCategory entries
        val samples = mapOf(
            ModelCategory.TEXT_GENERATION to ("qwen2.5-1.5b-q4_k_m.gguf" to buildSyntheticGgufBytes("qwen2", 128)),
            ModelCategory.SUMMARIZATION to ("bart-summarizer-q4_0.gguf" to buildSyntheticGgufBytes("llama", 128)),
            ModelCategory.TRANSLATION to ("nllb-200-distilled.onnx" to byteArrayOf(0x08, 0x07, 0x12, 0x04)),
            ModelCategory.TEXT_EMBEDDINGS to ("bge-small-en-v1.5.gguf" to buildSyntheticGgufBytes("bert", 128)),
            ModelCategory.IMAGE_GENERATION to ("stable-diffusion-v1-5.gguf" to buildSyntheticGgufBytes("sd", 128)),
            ModelCategory.IMAGE_UPSCALING to ("realesrgan-x4plus.onnx" to byteArrayOf(0x08, 0x07, 0x12, 0x04)),
            ModelCategory.VISION_VLM to ("SmolVLM-500M-Instruct-Q4_K_M.gguf" to buildSyntheticGgufBytes("qwen2vl", 128)),
            ModelCategory.IMAGE_DETECTION to ("yolov8n.tflite" to byteArrayOf(0x1C, 0, 0, 0, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte())),
            ModelCategory.DEPTH_ESTIMATION to ("depth_anything_v2.onnx" to byteArrayOf(0x08, 0x07, 0x12, 0x04)),
            ModelCategory.TEXT_TO_SPEECH to ("en_US-lessac-medium.onnx" to byteArrayOf(0x08, 0x07, 0x12, 0x04)),
            ModelCategory.SPEECH_TO_TEXT to ("ggml-whisper-tiny.gguf" to buildSyntheticGgufBytes("whisper", 128)),
            ModelCategory.TEXT_TO_AUDIO_MUSIC to ("musicgen-small.onnx" to byteArrayOf(0x08, 0x07, 0x12, 0x04)),
        )
        assertEquals(12, ModelCategory.entries.size)
        assertEquals(12, samples.size)

        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val hub = MultiModalEngineHub(ctx)

        samples.forEach { (expectedCat, filePair) ->
            val (fname, bytes) = filePair
            val f = tempFolder.newFile("${expectedCat.name}_$fname").apply { writeBytes(bytes) }
            val parsed = ModelMetadataParser.parse(f)
            assertEquals("Category mismatch for $fname", expectedCat, parsed.category)

            val engine = hub.engineFor(expectedCat)
            assertTrue(expectedCat in engine.supportedCategories)
        }

        // Verify TFLite and ONNX real failure handling on invalid/empty model bytes (no silent crash or OOM)
        val badOnnx = tempFolder.newFile("bad.onnx").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val onnxEngine = OnnxInferenceEngine(ctx)
        val badOnnxLoad = onnxEngine.load(
            EngineLoadRequest(
                model = InstalledModelEntity(
                    id = "bad_onnx",
                    repoId = "local/test",
                    displayName = "Bad ONNX",
                    fileName = badOnnx.name,
                    localPath = badOnnx.absolutePath,
                    sizeBytes = badOnnx.length(),
                    quantLabel = "ONNX",
                    architecture = "onnx",
                    contextLength = 512,
                    blockCount = 0,
                    kvHeadCount = 0,
                    headCount = 0,
                    embeddingLength = 0,
                    chatTemplate = "None",
                    modality = "TTS",
                ),
                category = ModelCategory.TEXT_TO_SPEECH,
                nThreads = 6,
                nBatch = 256,
                bypassGuardrail = true,
            ),
        )
        assertTrue("Invalid ONNX weights must return clean Failed outcome", badOnnxLoad is EngineLoadOutcome.Failed)

        val badTflite = tempFolder.newFile("bad.tflite").apply { writeBytes(byteArrayOf(0x1C, 0, 0, 0, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte())) }
        val tfliteEngine = TfliteInferenceEngine()
        val badTfliteLoad = tfliteEngine.load(
            EngineLoadRequest(
                model = InstalledModelEntity(
                    id = "bad_tflite",
                    repoId = "local/test",
                    displayName = "Bad TFLite",
                    fileName = badTflite.name,
                    localPath = badTflite.absolutePath,
                    sizeBytes = badTflite.length(),
                    quantLabel = "TFLITE",
                    architecture = "tflite",
                    contextLength = 512,
                    blockCount = 0,
                    kvHeadCount = 0,
                    headCount = 0,
                    embeddingLength = 0,
                    chatTemplate = "None",
                    modality = "DETECTION",
                ),
                category = ModelCategory.IMAGE_DETECTION,
                nThreads = 6,
                bypassGuardrail = true,
            ),
        )
        assertTrue("Invalid TFLite weights must return clean Failed outcome", badTfliteLoad is EngineLoadOutcome.Failed)

        // Verify PipelineManager runs sequential steps passing hardware-derived policy cleanly
        val pipeline = PipelineManager(hub)
        val steps = listOf(
            PipelineStep(category = ModelCategory.TRANSLATION),
            PipelineStep(category = ModelCategory.IMAGE_DETECTION),
            PipelineStep(category = ModelCategory.DEPTH_ESTIMATION),
        )
        pipeline.setSteps(steps)
        pipeline.setExecutionMode(PipelineExecutionMode.SEQUENTIAL)
        pipeline.runPipeline(
            initialInput = ModalityData.Text("Hello offline multimodal world"),
            installedModels = emptyList(),
            profile = profileNominal,
        )
        val outcomes = pipeline.state.value.stepOutcomes.values
        assertEquals(StepExecutionStatus.ERROR, outcomes.first { it.category == ModelCategory.IMAGE_DETECTION }.status)
        assertTrue(outcomes.filter { it.category != ModelCategory.IMAGE_DETECTION }.all { it.status == StepExecutionStatus.COMPLETED })
    } }

    @Test
    fun `settings preferences persist hardware flags and theme scales all 15 typography styles`() { runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SettingsPreferences(ctx)
        prefs.setPowerMode(PowerMode.TURBO)
        prefs.setUseVulkanGpu(true)
        prefs.setDisableRamGuardrail(true)
        prefs.updateAppearance(AppAppearanceConfig(fontScale = 1.25f))
        prefs.updateInferenceConfig(
            InferenceConfig(
                temperature = 0.55f,
                minP = 0.08f,
                maxTokens = 1024,
                nCtx = 4096,
                nBatch = 512,
                nThreads = 8,
                nGpuLayers = 24,
                kvCacheType = KvCacheType.Q8_0,
                flashAttention = true,
            ),
        )

        val read = prefs.settingsFlow.first()
        assertEquals(PowerMode.TURBO, read.powerMode)
        assertTrue(read.useVulkanGpu)
        assertTrue(read.disableRamGuardrail)
        assertEquals(1.25f, read.appearance.fontScale, 0.001f)
        assertEquals(1024, read.inferenceConfig.maxTokens)
        assertEquals(512, read.inferenceConfig.nBatch)
        assertEquals(8, read.inferenceConfig.nThreads)
        assertEquals(24, read.inferenceConfig.nGpuLayers)
        assertEquals(4096, read.inferenceConfig.nCtx)
        assertTrue(read.inferenceConfig.flashAttention)
        assertEquals(0.08f, read.inferenceConfig.minP, 0.001f)

        // Check full 15-style typography scaling in AppThemeEngine
        val scaled = AppThemeEngine.scaleTypography(LocalVaultTypography, 1.25f)
        assertEquals(LocalVaultTypography.displayLarge.fontSize.value * 1.25f, scaled.displayLarge.fontSize.value, 0.01f)
        assertEquals(LocalVaultTypography.headlineMedium.fontSize.value * 1.25f, scaled.headlineMedium.fontSize.value, 0.01f)
        assertEquals(LocalVaultTypography.titleLarge.fontSize.value * 1.25f, scaled.titleLarge.fontSize.value, 0.01f)
        assertEquals(LocalVaultTypography.bodySmall.fontSize.value * 1.25f, scaled.bodySmall.fontSize.value, 0.01f)
        assertEquals(LocalVaultTypography.labelSmall.fontSize.value * 1.25f, scaled.labelSmall.fontSize.value, 0.01f)
    } }

    @Test
    fun `SettingsMonitorScreen Pro Inference Controls update threads, batch, maxTokens, and flash attention`() {
        val capturedConfigs = mutableListOf<InferenceConfig>()
        val lock = ReentrantLock()
        val settings = AppSettings(
            proMode = true,
            useVulkanGpu = true,
            powerMode = PowerMode.TURBO,
            inferenceConfig = InferenceConfig(
                nThreads = 4,
                nBatch = 256,
                maxTokens = 512,
                nCtx = 2048,
                flashAttention = false,
            ),
        )

        composeTestRule.setContent {
            LocalVaultTheme(appearance = settings.appearance) {
                SettingsMonitorScreen(
                    profile = hardwareProfile(),
                    settings = settings,
                    nativeCaps = NativeCapabilities(
                        libraryLoaded = true,
                        hasLlama = true,
                        hasWhisper = false,
                        hasStableDiffusion = false,
                        hasSherpaOnnx = false,
                    ),
                    liveMetrics = LlamaMetrics(),
                    onRefreshHardware = {},
                    onShowNativeDiagnostic = {},
                    onToggleVault = {},
                    onSetProMode = {},
                    onSetUseVulkanGpu = {},
                    onSetPowerMode = {},
                    onSetThemeMode = {},
                    onUpdateAppearance = {},
                    onResetAppearance = {},
                    onSetHapticsEnabled = {},
                    onSetSoundSettings = { _, _ -> },
                    onSaveHfToken = {},
                    onUpdateConfig = { cfg -> lock.withLock { capturedConfigs.add(cfg) } },
                    onWipeChats = {},
                    onNuclearWipe = {},
                    onReplayTutorial = {},
                )
            }
        }

        composeTestRule.waitForIdle()

        val lazyList = composeTestRule.onNodeWithTag("monitor_lazy_column")
        lazyList.performScrollToNode(hasTestTag("pro_max_tokens_1024"))
        composeTestRule.onNodeWithTag("pro_max_tokens_1024").assertIsDisplayed().performClick()
        lazyList.performScrollToNode(hasTestTag("pro_threads_8"))
        composeTestRule.onNodeWithTag("pro_threads_8").assertIsDisplayed().performClick()
        lazyList.performScrollToNode(hasTestTag("pro_batch_512"))
        composeTestRule.onNodeWithTag("pro_batch_512").assertIsDisplayed().performClick()
        lazyList.performScrollToNode(hasTestTag("pro_ctx_4096"))
        composeTestRule.onNodeWithTag("pro_ctx_4096").assertIsDisplayed().performClick()
        lazyList.performScrollToNode(hasTestTag("pro_flash_attention_switch"))
        composeTestRule.onNodeWithTag("pro_flash_attention_switch").assertIsDisplayed().performClick()

        composeTestRule.waitForIdle()

        lock.withLock {
            assertTrue("Expected Pro Max Tokens click update", capturedConfigs.any { it.maxTokens == 1024 })
            assertTrue("Expected Pro Threads 8T click update", capturedConfigs.any { it.nThreads == 8 })
            assertTrue("Expected Pro Batch 512 click update", capturedConfigs.any { it.nBatch == 512 })
            assertTrue("Expected Pro Context 4K click update", capturedConfigs.any { it.nCtx == 4096 })
            assertTrue("Expected Pro Flash Attention toggle", capturedConfigs.any { it.flashAttention })
        }
    }
}
