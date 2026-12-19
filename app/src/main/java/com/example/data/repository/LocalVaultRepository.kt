package com.example.data.repository

import com.example.core.security.KeystoreManager
import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.InstalledModelDao
import com.example.data.local.InstalledModelEntity
import com.example.data.local.StudioArtifactEntity
import com.example.data.local.StudioDao
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
data class ChatSession(
    val id: String,
    val title: String,
    val modelId: String?,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

@Immutable
data class ChatMessage(
    val id: Long,
    val sessionId: String,
    val role: String,
    val content: String,
    val imageUri: String?,
    val tokensPerSec: Double,
    val latencyMs: Long,
    val timestampEpochMs: Long,
)

class LocalVaultRepository(
    private val modelDao: InstalledModelDao,
    private val chatDao: ChatDao,
    private val studioDao: StudioDao,
) {
    val installedModels: Flow<List<InstalledModelEntity>> = modelDao.observeAll()
    val studioArtifacts: Flow<List<StudioArtifactEntity>> = studioDao.observeAll()

    val chatSessions: Flow<List<ChatSession>> = chatDao.observeSessions().map { list ->
        list.map { e ->
            ChatSession(
                id = e.id,
                title = KeystoreManager.decrypt(e.titleEncrypted).ifBlank { "Untitled Chat" },
                modelId = e.modelId,
                createdAtEpochMs = e.createdAtEpochMs,
                updatedAtEpochMs = e.updatedAtEpochMs,
            )
        }
    }

    fun observeMessages(sessionId: String): Flow<List<ChatMessage>> =
        chatDao.observeMessages(sessionId).map { list ->
            list.map { e ->
                ChatMessage(
                    id = e.id,
                    sessionId = e.sessionId,
                    role = e.role,
                    content = KeystoreManager.decrypt(e.contentEncrypted),
                    imageUri = e.imageUri,
                    tokensPerSec = e.tokensPerSec,
                    latencyMs = e.latencyMs,
                    timestampEpochMs = e.timestampEpochMs,
                )
            }
        }

    suspend fun getMessagesSnapshot(sessionId: String): List<ChatMessage> =
        chatDao.getMessagesSnapshot(sessionId).map { e ->
            ChatMessage(
                id = e.id,
                sessionId = e.sessionId,
                role = e.role,
                content = KeystoreManager.decrypt(e.contentEncrypted),
                imageUri = e.imageUri,
                tokensPerSec = e.tokensPerSec,
                latencyMs = e.latencyMs,
                timestampEpochMs = e.timestampEpochMs,
            )
        }

    suspend fun ensureSession(sessionId: String, title: String, modelId: String?) {
        val existing = chatDao.getSessionById(sessionId)
        val now = System.currentTimeMillis()
        if (existing == null) {
            chatDao.upsertSession(
                ChatSessionEntity(
                    id = sessionId,
                    titleEncrypted = KeystoreManager.encrypt(title.trim().ifBlank { "New Chat" }),
                    modelId = modelId,
                    createdAtEpochMs = now,
                    updatedAtEpochMs = now,
                ),
            )
        } else {
            chatDao.touchSession(sessionId, now)
        }
    }

    suspend fun renameSession(sessionId: String, newTitle: String) {
        val clean = newTitle.trim().ifBlank { "Untitled Chat" }.take(80)
        chatDao.renameSession(sessionId, KeystoreManager.encrypt(clean), System.currentTimeMillis())
    }

    suspend fun deleteSession(sessionId: String) {
        chatDao.deleteMessagesForSession(sessionId)
        chatDao.deleteSessionById(sessionId)
    }

    suspend fun deleteMessagesFromId(sessionId: String, fromMessageId: Long) {
        chatDao.deleteMessagesFromId(sessionId, fromMessageId)
    }

    suspend fun addMessage(
        sessionId: String,
        role: String,
        content: String,
        imageUri: String? = null,
        tokensPerSec: Double = 0.0,
        latencyMs: Long = 0L,
    ) {
        val now = System.currentTimeMillis()
        chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                contentEncrypted = KeystoreManager.encrypt(content),
                imageUri = imageUri,
                tokensPerSec = tokensPerSec,
                latencyMs = latencyMs,
                timestampEpochMs = now,
            ),
        )
        chatDao.touchSession(sessionId, now)
    }

    suspend fun exportSessionAsMarkdown(sessionId: String): String {
        val session = chatDao.getSessionById(sessionId)
        val title = session?.let { KeystoreManager.decrypt(it.titleEncrypted) }?.ifBlank { "LocalVault Chat" }
            ?: "LocalVault Chat"
        val messages = getMessagesSnapshot(sessionId)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return buildString {
            appendLine("# $title")
            appendLine()
            appendLine("> Exported from **LocalVault** (100% Offline AI) on ${fmt.format(Date())}")
            appendLine()
            appendLine("---")
            appendLine()
            messages.forEach { m ->
                val who = if (m.role == "user") "**You**" else "**Assistant**"
                val meta = if (m.role == "assistant" && m.tokensPerSec > 0.0) {
                    String.format(Locale.US, " · %.1f tok/s", m.tokensPerSec)
                } else ""
                appendLine("### $who$meta")
                appendLine()
                appendLine(m.content)
                appendLine()
            }
        }.trim()
    }

    suspend fun upsertModel(model: InstalledModelEntity) = modelDao.upsert(model)

    suspend fun updateModelEnginePreference(modelId: String, engineKey: String) =
        modelDao.updateEnginePreference(modelId, engineKey)

    suspend fun updateMmprojPairing(modelId: String, mmprojId: String?, mmprojPath: String?) =
        modelDao.updateMmprojPairing(modelId, mmprojId, mmprojPath)

    suspend fun updateModelClassification(
        modelId: String,
        role: String,
        isEmbedding: Boolean,
        modality: String,
        category: String = "TEXT_GENERATION",
        format: String = "GGUF",
        engineType: String = "LLAMA_CPP",
    ) = modelDao.updateModelClassification(modelId, role, isEmbedding, modality, category, format, engineType)

    suspend fun getModel(id: String): InstalledModelEntity? = modelDao.getById(id)

    suspend fun deleteModelAndFile(model: InstalledModelEntity) {
        runCatching { File(model.localPath).delete() }
        modelDao.deleteById(model.id)
    }

    suspend fun wipeChatsOnly() {
        chatDao.clearAllMessages()
        chatDao.clearAllSessions()
        studioDao.clearAll()
    }

    suspend fun fullNuclearWipe(modelsDir: File) {
        wipeChatsOnly()
        modelDao.deleteAll()
        runCatching { modelsDir.deleteRecursively() }
        modelsDir.mkdirs()
        KeystoreManager.wipeMasterKey()
    }
}
