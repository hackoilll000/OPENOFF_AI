package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "installed_models")
data class InstalledModelEntity(
    @PrimaryKey val id: String,
    val repoId: String,
    val displayName: String,
    val fileName: String,
    val localPath: String,
    val sizeBytes: Long,
    val quantLabel: String,
    val architecture: String,
    val contextLength: Int,
    val blockCount: Int,
    val kvHeadCount: Int,
    val headCount: Int,
    val embeddingLength: Int,
    val chatTemplate: String,
    val modality: String = "LLM", // LLM, Vision, Audio, Image
    val systemPromptEncrypted: String = "",
    val lastBenchmarkPrefillTps: Double = 0.0,
    val lastBenchmarkDecodeTps: Double = 0.0,
    val lastBenchmarkTtftMs: Double = 0.0,
    val enginePreference: String = "auto",
    val modelRole: String = "TEXT_LLM",
    val pairedMmprojPath: String? = null,
    val pairedMmprojId: String? = null,
    val expectedSizeBytes: Long = 0L,
    val isEmbeddingModel: Boolean = false,
    val modelCategory: String = "TEXT_GENERATION",
    val modelFormat: String = "GGUF",
    val engineType: String = "LLAMA_CPP",
    val installedAtEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val titleEncrypted: String,
    val modelId: String?,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: String,
    val role: String, // "user", "assistant", "system"
    val contentEncrypted: String,
    val imageUri: String? = null,
    val tokensPerSec: Double = 0.0,
    val latencyMs: Long = 0L,
    val timestampEpochMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "studio_artifacts")
data class StudioArtifactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val kind: String, // "image" | "video"
    val promptEncrypted: String,
    val negativePromptEncrypted: String,
    val aspectRatio: String,
    val steps: Int,
    val seed: Long,
    val filePath: String,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
)
