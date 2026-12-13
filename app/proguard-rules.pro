# R8 / ProGuard rules for G1 Companion (Stage 3).
#
# The app is unusual for R8: almost all of its heavy lifting happens behind JNI and reflection-driven
# entry points (names are resolved from C++ strings and from class names inside ONNX/Sherpa/ML Kit).
# Anything R8 renames breaks at runtime only in the *release* build, which is why the release APK is
# verified on the Pixel 7 with a full Audio Lab run instead of trusting the build alone.
#
# Rules are grouped by the dependency that needs them.

# ---------------------------------------------------------------------------------------------
# App entry points
# ---------------------------------------------------------------------------------------------
# Application subclass named from AndroidManifest (android:name=".G1Application").
-keep class com.jstar.g1companion.G1Application { *; }

# JNI bridges: the C++ side resolves these by their exact Java names (Java_com_example_...).
-keep class com.jstar.g1companion.cpp.Cpp { *; }
-keep class com.jstar.g1companion.translator.SentencePieceProcessorJava { *; }
-keep class com.jstar.g1companion.assistant.LfmLlamaNative { *; }
-keep class com.jstar.g1companion.assistant.LfmLlamaNative$TokenSink { *; }

# `native` method names are resolved by JNI symbol, so they must never be renamed.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# ---------------------------------------------------------------------------------------------
# Sherpa-ONNX (bundled as a static-linked AAR)
# ---------------------------------------------------------------------------------------------
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclassmembers class com.k2fsa.sherpa.onnx.** { *; }

# ---------------------------------------------------------------------------------------------
# ONNX Runtime
# ---------------------------------------------------------------------------------------------
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
# ORT loads its native library and reflects over generated tensor classes.
-keepclassmembers class ai.onnxruntime.** {
    <init>(...);
    native <methods>;
}

# ---------------------------------------------------------------------------------------------
# TensorFlow Lite / YAMNet classifier
# ---------------------------------------------------------------------------------------------
-keep class org.tensorflow.lite.** { *; }
-keep class org.tensorflow.lite.support.** { *; }
-dontwarn org.tensorflow.lite.**
-keepclassmembers class * implements org.tensorflow.lite.Interpreter$* { *; }

# ---------------------------------------------------------------------------------------------
# ML Kit (language-id + translate)
# ---------------------------------------------------------------------------------------------
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
-dontwarn com.google.mlkit.**
# ML Kit registers its model loaders through this interface.
-keep class * implements com.google.mlkit.common.internal.MlKitComponentRegistrar { *; }

# ---------------------------------------------------------------------------------------------
# Nordic BLE
# ---------------------------------------------------------------------------------------------
-keep class no.nordicsemi.android.** { *; }
-dontwarn no.nordicsemi.android.**
# BLE callback proxies are created by name from the library.
-keepclassmembers class no.nordicsemi.android.ble.** { *; }

# ---------------------------------------------------------------------------------------------
# OkHttp / Okio (reflection over TLS providers and platform helpers)
# ---------------------------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keep class okhttp3.internal.platform.** { *; }
-keep class okhttp3.internal.publicsuffix.** { *; }

# ---------------------------------------------------------------------------------------------
# Lottie + Coil (SVG decode uses reflection over XML/SVG classes)
# ---------------------------------------------------------------------------------------------
-keep class com.airbnb.lottie.** { *; }
-dontwarn com.airbnb.lottie.**
-keep class coil.** { *; }
-dontwarn coil.**
-dontwarn com.caverock.androidsvg.**

# ---------------------------------------------------------------------------------------------
# Kotlin / coroutines / Compose plumbing that R8 cannot see through
# ---------------------------------------------------------------------------------------------
-dontwarn kotlinx.coroutines.**
-keepclassmembers class kotlinx.coroutines.** { volatile <fields>; }
# Compose keeps its own metadata; only the runtime's service loader needs help.
-keep class androidx.compose.runtime.** { *; }
-dontwarn androidx.compose.**

# Enum values are used by name (settings persistence stores enum names as strings).
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Parcelable / Serializable used across BLE callbacks.
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# Keep annotations used at runtime (ML Kit / BLE read them).
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# ---------------------------------------------------------------------------------------------
# Diagnostics: keep line numbers so a release crash report is still readable, but hide the source
# file names. This does not affect size meaningfully.
# ---------------------------------------------------------------------------------------------
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# WorkManager instantiates workers by class name from its database, so R8 must keep the class and its
# (Context, WorkerParameters) constructor. ModelExtractionWorker finalises model downloads.
-keep class com.jstar.g1companion.download.ModelExtractionWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}