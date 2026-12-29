package com.anyaagent.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TaskEntity::class, CacheEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AnyaDatabase : RoomDatabase() {

    abstract fun taskDao(): TaskDao
    abstract fun cacheDao(): CacheDao

    companion object {
        @Volatile
        private var instance: AnyaDatabase? = null

        fun get(context: Context): AnyaDatabase = instance ?: synchronized(this) {
            // v2 adds the immutable original user request/authority columns. Old v1
            // checkpoints have no frozen user request, so dropping them is intentional:
            // resuming one could otherwise use a model-rewritten goal as authority.
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AnyaDatabase::class.java,
                "anya.db"
            ).fallbackToDestructiveMigration().build().also { instance = it }
        }
    }
}
