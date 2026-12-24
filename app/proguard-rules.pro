# kotlinx.serialization：保留生成的序列化器与 Companion
-keepattributes *Annotation*, InnerClasses, Signature, RuntimeVisibleAnnotations, AnnotationDefault
-keepclassmembers class **$$serializer {
    *;
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aimusic.player.data.remote.**$$serializer {
    *;
}
-keepclassmembers class com.aimusic.player.data.remote.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}

# Retrofit：保留接口方法签名与泛型
-keepattributes Signature, Exceptions
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# Media3 / OkHttp / Room 依赖自带 consumer rules，无需额外保留
