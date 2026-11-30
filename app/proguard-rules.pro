# Vosk calls into its native library through JNA, which needs the Java side intact.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

# kotlinx.serialization keeps generated serializers through its bundled consumer rules.
