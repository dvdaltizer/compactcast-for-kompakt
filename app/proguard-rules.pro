# Names stay as written, so a crash or a Report a problem still reads plainly. The speed comes from R8's inlining and
# shrinking, not from short names.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Vosk reaches its native library through JNA, which finds classes and fields by name.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
