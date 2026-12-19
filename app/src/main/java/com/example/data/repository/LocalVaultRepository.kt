package com.example.data.repository

import com.example.core.security.KeystoreManager
import com.example.data.local.ChatDao
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.InstalledModelDao
import com.example.data.local.InstalledModelEntity
import com.example.data.local.StudioArtifactEntity
import com.example.data.local.StudioDao
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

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

    suspend fun ensureSession(sessionId: String, title: String, modelId: String?) {
        chatDao.upsertSession(
            ChatSessionEntity(
                id = sessionId,
                titleEncrypted = KeystoreManager.encrypt(title),
                modelId = modelId,
                updatedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun addMessage(
        sessionId: String,
        role: String,
        content: String,
        imageUri: String? = null,
        tokensPerSec: Double = 0.0,
        latencyMs: Long = 0L,
    ) {
        chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                contentEncrypted = KeystoreManager.encrypt(content),
                imageUri = imageUri,
                tokensPerSec = tokensPerSec,
                latencyMs = latencyMs,
            ),
        )
    }

    suspend fun upsertModel(model: InstalledModelEntity) = modelDao.upsert(model)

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
