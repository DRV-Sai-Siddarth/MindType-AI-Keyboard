-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# AIDL Binder Interfaces & Stubs
-keep interface com.mindtype.ai.keyboard.ai.IAICallback { *; }
-keep interface com.mindtype.ai.keyboard.ai.IAIEngineService { *; }
-keep class com.mindtype.ai.keyboard.ai.IAICallback$Stub { *; }
-keep class com.mindtype.ai.keyboard.ai.IAIEngineService$Stub { *; }
-keepclassmembers class * implements android.os.IInterface {
    <fields>;
    <methods>;
}

# Room Database Entities & DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# OkHttp & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# AndroidX Security Crypto / Tink
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}