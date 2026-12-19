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

    @Query("DELETE FROM installed_models")
    suspend fun deleteAll()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAtEpochMs DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestampEpochMs ASC")
    fun observeMessages(sessionId: String): Flow<List<ChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: ChatSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity)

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
    version = 1,
    exportSchema = false,
)
abstract class LocalVaultDatabase : RoomDatabase() {
    abstract fun installedModelDao(): InstalledModelDao
    abstract fun chatDao(): ChatDao
    abstract fun studioDao(): StudioDao

    companion object {
        @Volatile
        private var INSTANCE: LocalVaultDatabase? = null

        fun getInstance(context: Context): LocalVaultDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalVaultDatabase::class.java,
                    "localvault_encrypted.db",
                ).build().also { INSTANCE = it }
            }
    }
}
