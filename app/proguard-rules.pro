# Keep data classes and enums parsed with org.json / Android framework cleanly
-keepattributes *Annotation*, Signature
-keepclassmembers enum com.turbospork.agent.data.api.* { *; }
-keepclassmembers class com.turbospork.agent.data.api.AgentAction { *; }
-keepclassmembers class com.turbospork.agent.data.api.DiscoveredModel { *; }
-keepclassmembers class com.turbospork.agent.data.api.ProviderHealthSnapshot { *; }
-keep class com.turbospork.agent.data.security.SecretRedactor { *; }
-keep class com.turbospork.agent.service.accessibility.ScreenControlAccessibilityService { *; }
-keep class com.turbospork.agent.service.notification.SmartNotificationListener { *; }
-keep class com.turbospork.agent.service.agent.AgentForegroundService { *; }
-keep class com.turbospork.agent.service.agent.AgentQuickSettingsTileService { *; }
-keep class com.turbospork.agent.ui.FloatingOverlayService { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
