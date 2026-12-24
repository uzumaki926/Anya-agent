package com.anyaagent.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [TaskEntity::class, CacheEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AnyaDatabase : RoomDatabase() {

    abstract fun taskDao(): TaskDao
    abstract fun cacheDao(): CacheDao

    companion object {
        @Volatile
        private var instance: AnyaDatabase? = null

        fun get(context: Context): AnyaDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AnyaDatabase::class.java,
                "anya.db"
            ).fallbackToDestructiveMigration().build().also { instance = it }
        }
    }
}

