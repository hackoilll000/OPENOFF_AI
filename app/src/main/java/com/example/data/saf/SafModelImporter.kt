package com.example.data.saf

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.hub.GgufHeaderParser
import com.example.domain.model.GgufMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

data class ImportedModelResult(
    val displayName: String,
    val localFile: File,
    val sizeBytes: Long,
    val quantLabel: String,
    val metadata: GgufMetadata?,
)

/**
 * Zero-permission Storage Access Framework (SAF) local model importer for
 * pre-downloaded `.gguf`, `.onnx`, `.safetensors`, and `.bin` files.
 */
class SafModelImporter(private val context: Context) {

    suspend fun importModel(uri: Uri): Result<ImportedModelResult> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            var displayName = "imported_model.gguf"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = cursor.getString(idx) ?: displayName
                }
            }
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val modelsDir = runCatching {
                File(context.filesDir, "models").apply { mkdirs() }
            }.getOrElse {
                File(context.cacheDir, "models").apply { mkdirs() }
            }
            val expectedBytes = runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0) c.getLong(idx) else 0L
                    } else 0L
                } ?: 0L
            }.getOrDefault(0L)
            val freeBytes = runCatching { android.os.StatFs(modelsDir.path).availableBytes }.getOrNull()
            if (freeBytes != null && expectedBytes > 0L && freeBytes < (expectedBytes * 1.15).toLong()) {
                throw IllegalStateException("Not enough app storage. Need ~${(expectedBytes * 1.15 / (1024 * 1024)).toLong()} MB free.")
            }
            val bundleStem = safeName.substringBeforeLast('.').ifBlank { "imported_model" }
            val bundleDir = File(modelsDir, "local__$bundleStem").apply { mkdirs() }
            val target = File(bundleDir, safeName)

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                    }
                    output.fd.sync()
                }
            } ?: throw IllegalStateException("Unable to read selected file.")

            val meta = runCatching {
                target.inputStream().use { ins ->
                    val hdr = ByteArray(65536)
                    val len = ins.read(hdr)
                    if (len > 24) GgufHeaderParser.parse(hdr.copyOf(len)) else null
                }
            }.getOrNull()

            ImportedModelResult(
                displayName = displayName,
                localFile = target,
                sizeBytes = target.length(),
                quantLabel = meta?.fileTypeLabel?.takeIf { it != "GGUF" }
                    ?: GgufHeaderParser.inferQuantFromFilename(displayName),
                metadata = meta,
            )
        }
    }

    /**
     * Copies a user-selected companion file (`.onnx.json`, `tokens.txt`, `tokenizer.json`,
     * `config.json`, `mmproj-*.gguf`, `vae` weights, etc.) directly into the model's
     * bundle folder using its exact expected relative filename.
     */
    suspend fun importCompanionFileToFolder(
        uri: Uri,
        bundleDir: File,
        targetRelativePath: String,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val safeSegments = targetRelativePath.replace('\\', '/')
                .split('/')
                .map { it.replace(Regex("[^a-zA-Z0-9._-]"), "_") }
                .filter { it.isNotBlank() && it != "." && it != ".." }
            require(safeSegments.isNotEmpty()) { "Invalid companion filename" }

            var targetDir = bundleDir
            for (i in 0 until safeSegments.size - 1) {
                targetDir = File(targetDir, safeSegments[i])
            }
            targetDir.mkdirs()
            val target = File(targetDir, safeSegments.last())

            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                    }
                    output.fd.sync()
                }
            } ?: throw IllegalStateException("Unable to read selected companion file.")
            target
        }
    }
}
