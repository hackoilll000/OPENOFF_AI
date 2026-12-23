# LocalVault ProGuard / R8 Rules
# Zero telemetry, zero Firebase, zero Ads SDKs present.

# Keep line numbers & source names for local crash-loop diagnostics only
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

# Preserve all JNI native methods and bridge classes for liblocalvault_core.so
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-keep class com.example.core.nativebridge.** { *; }
-keep interface com.example.core.nativebridge.** { *; }
-keep class org.nehuatl.llamacpp.** { *; }
-keep class com.rnllama.** { *; }

# Keep exact JNI callback method signatures invoked from C++ threads
-keep class * implements com.example.core.nativebridge.LlamaStreamCallback {
    public void onToken(java.lang.String);
    public void onComplete();
    public void onError(java.lang.String);
}
-keep class * implements com.example.core.nativebridge.TokenCallback {
    public boolean onToken(java.lang.String, boolean);
}
-keep class * implements com.example.core.nativebridge.ProgressCallback {
    public boolean onProgress(int, int, java.lang.String);
}

# Moshi JSON codegen & Hugging Face / GitHub Release API DTOs
-keep class com.example.data.hub.dto.** { *; }
-keep class com.example.core.update.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
}
-keep @com.squareup.moshi.JsonClass class * { *; }
-keep class kotlin.Metadata { *; }

# Retrofit interfaces & OkHttp
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Room local database entities & generated DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# Coroutines
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.internal.** { *; }

# Preserve model/GGUF telemetry enums & sealed classes referenced via reflection
-keep class com.example.domain.model.** { *; }

# ONNX Runtime Android & TensorFlow Lite JNI / native classes
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
