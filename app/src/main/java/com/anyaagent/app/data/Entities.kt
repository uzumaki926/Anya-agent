package com.anyaagent.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "task_state")
data class TaskEntity(
    @PrimaryKey val id: Int = 1,
    val goal: String,
    val plan: String,
    val steps: String,
    val updatedAt: Long
)

@Entity(tableName = "command_cache")
data class CacheEntity(
    @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
    val action: String,
    val createdAt: Long
)
