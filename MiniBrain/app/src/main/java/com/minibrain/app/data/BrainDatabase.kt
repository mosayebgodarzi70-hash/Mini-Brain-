package com.minibrain.app.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "memories")
data class Memory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "messages")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface BrainDao {
    @Query("SELECT * FROM memories ORDER BY createdAt DESC") fun observeMemories(): Flow<List<Memory>>
    @Query("SELECT * FROM memories ORDER BY createdAt DESC LIMIT 30") suspend fun recentMemories(): List<Memory>
    @Insert suspend fun addMemory(memory: Memory)
    @Query("DELETE FROM memories WHERE id = :id") suspend fun deleteMemory(id: Long)
    @Query("SELECT * FROM messages ORDER BY createdAt ASC") fun observeMessages(): Flow<List<ChatMessage>>
    @Insert suspend fun addMessage(message: ChatMessage)
    @Query("DELETE FROM messages") suspend fun clearMessages()
}

@Database(entities = [Memory::class, ChatMessage::class], version = 1, exportSchema = false)
abstract class BrainDatabase : RoomDatabase() {
    abstract fun dao(): BrainDao
    companion object {
        @Volatile private var INSTANCE: BrainDatabase? = null
        fun get(context: Context): BrainDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context.applicationContext, BrainDatabase::class.java, "mini_brain.db").build().also { INSTANCE = it }
        }
    }
}
