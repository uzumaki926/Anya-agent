package com.anyaagent.app.data

import android.content.Context
import com.anyaagent.app.core.GoalLock

/**
 * Room ke upar ek patli parat: task ka checkpoint aur repeat-command cache.
 * Dono disk par rehte hain, isliye app band hone par bhi bache rehte hain.
 */
class TaskStore(context: Context) {

    private val database = AnyaDatabase.get(context)
    private val taskDao = database.taskDao()
    private val cacheDao = database.cacheDao()

    data class Pending(
        val goal: String,
        val plan: List<String>,
        val steps: List<String>,
        /** The original user request, frozen before any model/screen rewrite. */
        val userGoal: String = goal,
        val userGoalFingerprint: String = GoalLock.freeze(goal).fingerprint,
        /** User-authored scene/skill/recipe authority lines only. */
        val trustedAuthority: List<String> = emptyList()
    )

    suspend fun save(
        goal: String,
        plan: List<String>,
        steps: List<String>,
        userGoal: String = goal,
        trustedAuthority: List<String> = emptyList()
    ) {
        val frozen = GoalLock.freeze(userGoal, trustedAuthority)
        taskDao.save(
            TaskEntity(
                goal = goal,
                plan = plan.joinToString("\n"),
                steps = steps.joinToString("\n"),
                updatedAt = System.currentTimeMillis(),
                userGoal = frozen.request,
                userGoalFingerprint = frozen.fingerprint,
                trustedAuthority = frozen.trustedAuthority.joinToString("\n")
            )
        )
    }

    suspend fun load(): Pending? {
        val row = taskDao.load() ?: return null
        if (row.goal.isBlank()) return null
        val original = row.userGoal.ifBlank { row.goal }
        return Pending(
            goal = row.goal,
            plan = row.plan.split("\n").filter { it.isNotBlank() },
            steps = row.steps.split("\n").filter { it.isNotBlank() },
            userGoal = original,
            userGoalFingerprint = row.userGoalFingerprint.ifBlank {
                GoalLock.freeze(original).fingerprint
            },
            trustedAuthority = row.trustedAuthority.split("\n").filter { it.isNotBlank() }
        )
    }

    suspend fun clear() {
        taskDao.clear()
    }

    suspend fun cachedAction(key: String): String? = cacheDao.get(key)

    suspend fun cacheAction(key: String, action: String) {
        cacheDao.put(CacheEntity(cacheKey = key, action = action, createdAt = System.currentTimeMillis()))
        // 7 din se purane cache hata do
        cacheDao.prune(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000)
    }
}
