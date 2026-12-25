package com.anyaagent.app.data

import android.content.Context

class TaskStore(context: Context) {

    private val database = AnyaDatabase.get(context)
    private val taskDao = database.taskDao()
    private val cacheDao = database.cacheDao()

    data class Pending(val goal: String, val plan: List<String>, val steps: List<String>)

    suspend fun save(goal: String, plan: List<String>, steps: List<String>) {
        taskDao.save(
            TaskEntity(
                goal = goal,
                plan = plan.joinToString("\n"),
                steps = steps.joinToString("\n"),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun load(): Pending? {
        val row = taskDao.load() ?: return null
        if (row.goal.isBlank()) return null
        return Pending(
            goal = row.goal,
            plan = row.plan.split("\n").filter { it.isNotBlank() },
            steps = row.steps.split("\n").filter { it.isNotBlank() }
        )
    }

    suspend fun clear() {
        taskDao.clear()
    }

    suspend fun cachedAction(key: String): String? = cacheDao.get(key)

    suspend fun cacheAction(key: String, action: String) {
        cacheDao.put(CacheEntity(cacheKey = key, action = action, createdAt = System.currentTimeMillis()))
        cacheDao.prune(System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000)
    }
}
