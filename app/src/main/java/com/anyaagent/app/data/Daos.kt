package com.anyaagent.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TaskDao {

    @Query("SELECT * FROM task_state WHERE id = 1")
    suspend fun load(): TaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(task: TaskEntity)

    @Query("DELETE FROM task_state")
    suspend fun clear()
}

@Dao
interface CacheDao {

    @Query("SELECT action FROM command_cache WHERE cache_key = :key")
    suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: CacheEntity)

    @Query("DELETE FROM command_cache WHERE createdAt < :before")
    suspend fun prune(before: Long)
}

