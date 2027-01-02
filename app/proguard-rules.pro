# ffmpeg-kit uses JNI + reflection; keep its classes intact if minification is enabled.
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**
-keep class com.arthenica.smartexception.** { *; }
-dontwarn com.arthenica.smartexception.**

# Media3 extractors, renderers and cast
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keep class org.jellyfin.media3.** { *; }
-dontwarn org.jellyfin.media3.**
-keep class org.checkerframework.** { *; }
-dontwarn org.checkerframework.**

# Keep WebView JavascriptInterface methods for Google Drive stream resolver in release builds
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# NewPipeExtractor + Rhino JS engine + Jsoup + Nanojson + OkHttp
-keep class org.schabi.newpipe.extractor.** { *; }
-dontwarn org.schabi.newpipe.extractor.**
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn org.jsoup.**
-dontwarn com.grack.nanojson.**
-dontwarn okhttp3.**
-dontwarn okio.**

# Google Cast SDK + MediaRouter + Play Services + Guava
-keep class com.example.muxmaster.cast.** { *; }
-keep class * implements com.google.android.gms.cast.framework.OptionsProvider { *; }
-keep class com.google.android.gms.cast.** { *; }
-keep class androidx.mediarouter.** { *; }
-dontwarn com.google.android.gms.**
-dontwarn androidx.mediarouter.**
-dontwarn android.support.v4.**
-dontwarn android.support.v7.**
-dontwarn com.google.android.datatransport.**
-dontwarn com.google.firebase.**
-dontwarn com.google.common.**
-dontwarn com.google.auto.value.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# Non-Android / desktop JDK / optional runtime classes referenced by third-party libraries
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn java.beans.**
-dontwarn java.rmi.**
-dontwarn java.lang.management.**
-dontwarn java.lang.instrument.**
-dontwarn java.lang.invoke.**
-dontwarn java.lang.ClassValue
-dontwarn java.lang.SafeVarargs
-dontwarn javax.annotation.**
-dontwarn javax.inject.**
-dontwarn javax.naming.**
-dontwarn javax.script.**
-dontwarn javax.lang.model.**
-dontwarn javax.xml.**
-dontwarn javax.imageio.**
-dontwarn javax.net.ssl.**
-dontwarn javax.crypto.**
-dontwarn javax.security.**
-dontwarn jdk.dynalink.**
-dontwarn sun.misc.**
-dontwarn sun.reflect.**
-dontwarn sun.nio.ch.**
-dontwarn com.sun.**
-dontwarn org.w3c.dom.**
-dontwarn org.xml.sax.**
-dontwarn org.xmlpull.v1.**
-dontwarn org.apache.http.**
-dontwarn org.jetbrains.annotations.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.slf4j.**
-dontwarn dalvik.system.**
-dontwarn libcore.io.**
-dontwarn android.os.SystemProperties
-dontwarn android.car.**
-dontwarn android.media.MediaRouter2**
-dontwarn kotlinx.coroutines.**

# Additional optional AndroidX, Cast Notification/Media, Protobuf, Apache & JDK classes referenced by dependencies
-dontwarn androidx.media.**
-dontwarn androidx.legacy.**
-dontwarn androidx.car.**
-dontwarn androidx.window.**
-dontwarn androidx.tracing.**
-dontwarn java.sql.**
-dontwarn javax.sql.**
-dontwarn java.applet.**
-dontwarn javax.accessibility.**
-dontwarn javax.activation.**
-dontwarn javax.tools.**
-dontwarn javax.transaction.**
-dontwarn org.ietf.jgss.**
-dontwarn org.omg.**
-dontwarn sun.security.**
-dontwarn sun.net.**
-dontwarn sun.util.**
-dontwarn jdk.internal.**
-dontwarn com.google.protobuf.**
-dontwarn com.google.gson.**
-dontwarn com.google.thirdparty.**
-dontwarn org.apache.commons.**
-dontwarn org.apache.log4j.**
-dontwarn org.apache.logging.**
-dontwarn org.codehaus.**
-dontwarn ch.qos.logback.**
-dontwarn kotlin.reflect.**

# Remaining optional AndroidX, Android framework, JDK, desugaring & library packages
-dontwarn androidx.profileinstaller.**
-dontwarn androidx.emoji2.**
-dontwarn androidx.savedstate.**
-dontwarn androidx.core.**
-dontwarn androidx.appcompat.**
-dontwarn androidx.compose.**
-dontwarn android.graphics.**
-dontwarn android.view.**
-dontwarn android.app.**
-dontwarn android.content.**
-dontwarn android.os.**
-dontwarn android.media.**
-dontwarn android.net.**
-dontwarn android.webkit.**
-dontwarn java.lang.module.**
-dontwarn java.lang.foreign.**
-dontwarn java.util.random.**
-dontwarn javax.microedition.**
-dontwarn org.nibor.autolink.**
-dontwarn j$.**

# Prevent R8 from aborting release builds over optional missing transitive classes in third-party AARs/JARs
-ignorewarnings

# Catch-all for any remaining optional/transitive missing classes in R8
-dontwarn *
-dontwarn **
