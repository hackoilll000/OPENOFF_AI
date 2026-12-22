package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface InstalledModelDao {
    @Query("SELECT * FROM installed_models ORDER BY installedAtEpochMs DESC")
    fun observeAll(): Flow<List<InstalledModelEntity>>

    @Query("SELECT * FROM installed_models WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): InstalledModelEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: InstalledModelEntity)

    @Query("DELETE FROM installed_models WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE installed_models SET enginePreference = :engineKey WHERE id = :id")
    suspend fun updateEnginePreference(id: String, engineKey: String)

    @Query("UPDATE installed_models SET pairedMmprojId = :mmprojId, pairedMmprojPath = :mmprojPath WHERE id = :id")
    suspend fun updateMmprojPairing(id: String, mmprojId: String?, mmprojPath: String?)

    @Query("UPDATE installed_models SET modelRole = :role, isEmbeddingModel = :isEmbedding, modality = :modality, modelCategory = :category, modelFormat = :format, engineType = :engineType WHERE id = :id")
    suspend fun updateModelClassification(
        id: String,
        role: String,
        isEmbedding: Boolean,
        modality: String,
        category: String = "TEXT_GENERATION",
        format: String = "GGUF",
        engineType: String = "LLAMA_CPP",
    )

    @Query("DELETE FROM installed_models")
    suspend fun deleteAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAtEpochMs DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: String): ChatSessionEntity?

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestampEpochMs ASC, id ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestampEpochMs ASC, id ASC")
    suspend fun getMessagesSnapshot(sessionId: String): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ChatSessionEntity)

    @Query("UPDATE chat_sessions SET titleEncrypted = :titleEncrypted, updatedAtEpochMs = :updatedAt WHERE id = :sessionId")
    suspend fun renameSession(sessionId: String, titleEncrypted: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET updatedAtEpochMs = :updatedAt WHERE id = :sessionId")
    suspend fun touchSession(sessionId: String, updatedAt: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId AND id >= :fromMessageId")
    suspend fun deleteMessagesFromId(sessionId: String, fromMessageId: Long)

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteMessagesForSession(sessionId: String)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSessionById(sessionId: String)

    @Query("DELETE FROM chat_messages")
    suspend fun clearAllMessages()

    @Query("DELETE FROM chat_sessions")
    suspend fun clearAllSessions()
}

@Dao
interface StudioDao {
    @Query("SELECT * FROM studio_artifacts ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<StudioArtifactEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(artifact: StudioArtifactEntity)

    @Query("DELETE FROM studio_artifacts")
    suspend fun clearAll()
}

@Database(
    entities = [
        InstalledModelEntity::class,
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        StudioArtifactEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class LocalVaultDatabase : RoomDatabase() {
    abstract fun installedModelDao(): InstalledModelDao
    abstract fun chatDao(): ChatDao
    abstract fun studioDao(): StudioDao

    companion object {
        @Volatile
        private var INSTANCE: LocalVaultDatabase? = null

        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE installed_models ADD COLUMN enginePreference TEXT NOT NULL DEFAULT 'auto'")
            }
        }

        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE installed_models ADD COLUMN modelRole TEXT NOT NULL DEFAULT 'TEXT_LLM'")
                db.execSQL("ALTER TABLE installed_models ADD COLUMN pairedMmprojPath TEXT")
                db.execSQL("ALTER TABLE installed_models ADD COLUMN pairedMmprojId TEXT")
                db.execSQL("ALTER TABLE installed_models ADD COLUMN expectedSizeBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE installed_models ADD COLUMN isEmbeddingModel INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE installed_models ADD COLUMN modelCategory TEXT NOT NULL DEFAULT 'TEXT_GENERATION'")
                db.execSQL("ALTER TABLE installed_models ADD COLUMN modelFormat TEXT NOT NULL DEFAULT 'GGUF'")
                db.execSQL("ALTER TABLE installed_models ADD COLUMN engineType TEXT NOT NULL DEFAULT 'LLAMA_CPP'")
            }
        }

        fun getInstance(context: Context): LocalVaultDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalVaultDatabase::class.java,
                    "localvault_encrypted.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build().also { INSTANCE = it }
            }
    }
}
