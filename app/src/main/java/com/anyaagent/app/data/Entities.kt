package com.anyaagent.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Adhura task — isi se resume hota hai. */
@Entity(tableName = "task_state")
data class TaskEntity(
    @PrimaryKey val id: Int = 1,
    /** Current plan goal/context (may be a scene/skill/brain rewrite). */
    val goal: String,
    /** Plan ke steps, "\n" se jude hue. */
    val plan: String,
    /** Jo steps ho chuke, "\n" se jude hue. */
    val steps: String,
    val updatedAt: Long,
    /** Immutable original user request — never overwritten by a model rewrite. */
    val userGoal: String = "",
    /** Fingerprint of [userGoal] for audit/debug. */
    val userGoalFingerprint: String = "",
    /** User-authored scene/skill/recipe authority lines, "\n" se jude hue. */
    val trustedAuthority: String = ""
)

/** Repeat command ka cache — dobara wahi command par 0 token. */
@Entity(tableName = "command_cache")
data class CacheEntity(
    @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
    val action: String,
    val createdAt: Long
)
