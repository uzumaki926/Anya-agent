package com.anyaagent.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Adhura task — isi se resume hota hai. */
@Entity(tableName = "task_state")
data class TaskEntity(
    @PrimaryKey val id: Int = 1,
    val goal: String,
    /** Plan ke steps, "\n" se jude hue. */
    val plan: String,
    /** Jo steps ho chuke, "\n" se jude hue. */
    val steps: String,
    val updatedAt: Long
)

/** Repeat command ka cache — dobara wahi command par 0 token. */
@Entity(tableName = "command_cache")
data class CacheEntity(
    @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
    val action: String,
    val createdAt: Long
)

