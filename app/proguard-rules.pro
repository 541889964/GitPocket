# Keep OkHttp / Okio runtime pieces used by the DoH resolver.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keep class com.gitpocket.app.** { *; }