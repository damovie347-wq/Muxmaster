# ffmpeg-kit uses JNI + reflection; keep its classes intact if minification is ever enabled.
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**

# Media3 extractors and renderers
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class org.checkerframework.** { *; }
-dontwarn org.checkerframework.**

# Keep WebView JavascriptInterface methods for Google Drive stream resolver in release builds
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipeExtractor + Rhino JS engine (Android'de olmayan masaüstü JDK sınıflarını yoksay)
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# Google Cast SDK + Media3 Cast
-keep class com.example.muxmaster.cast.MuxCastOptionsProvider { *; }
-keep class com.google.android.gms.cast.** { *; }
-dontwarn com.google.android.gms.cast.**
