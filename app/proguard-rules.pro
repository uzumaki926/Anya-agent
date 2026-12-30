# Entry points the system binds to.
-keep class com.anyaagent.app.MainActivity { *; }
-keep class com.anyaagent.app.AnyaApp { *; }
-keep class com.anyaagent.app.service.** { *; }

# Room generates *_Impl classes and DAO proxies that are loaded by reflection.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keepclassmembers class * {
    @androidx.room.* <fields>;
    @androidx.room.* <methods>;
}
-keep class com.anyaagent.app.data.** { *; }

# OkHttp optional platform classes.
-dontwarn okhttp3.**
-dontwarn okio.**
