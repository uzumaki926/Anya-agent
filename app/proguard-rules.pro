# Entry points the system binds to.
-keep class com.anyaagent.app.MainActivity { *; }
-keep class com.anyaagent.app.AnyaApp { *; }
-keep class com.anyaagent.app.service.ScreenAgentService { *; }
-keep class com.anyaagent.app.service.AgentForegroundService { *; }
-keep class com.anyaagent.app.service.OverlayService { *; }
-keep class com.anyaagent.app.service.AnyaTileService { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

