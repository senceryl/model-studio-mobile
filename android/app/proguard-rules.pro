# Model Studio R8 / ProGuard Rules

# Preserve Kotlin metadata, coroutines, and kotlinx.serialization generated serializers
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable
-keep class kotlin.Metadata { *; }
-keep class kotlinx.coroutines.** { *; }
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.modelstudio.mobile.**$$serializer { *; }
-keep,includedescriptorclasses class com.modelstudio.engine.**$$serializer { *; }
-keepclassmembers class com.modelstudio.mobile.** {
    *** Companion;
}
-keepclassmembers class com.modelstudio.engine.** {
    *** Companion;
}
-keepclasseswithmembers class com.modelstudio.mobile.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.modelstudio.engine.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Shizuku Binder/AIDL + reflection-invoked Shizuku.newProcess
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep interface rikka.shizuku.** { *; }
-keep interface moe.shizuku.** { *; }

# Sora Editor & TextMate / TM4E / Oniguruma (Joni / JCodings)
-keep class io.github.rosemoe.sora.** { *; }
-keep class org.eclipse.tm4e.** { *; }
-keep class org.joni.** { *; }
-keep class org.jcodings.** { *; }
-dontwarn org.eclipse.tm4e.**
-dontwarn org.joni.**
-dontwarn org.jcodings.**
-dontwarn io.github.rosemoe.sora.**

# AndroidX Biometric
-keep class androidx.biometric.** { *; }

# WebView JS bridge annotations (if added)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# OkHttp / Okio optional platform backends
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
-dontwarn javax.annotation.**
-dontwarn java.lang.invoke.**
