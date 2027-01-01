# R8 开启：裁剪无用代码并优化；不混淆类名，保留测试模式日志/堆栈可读性。
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# kotlinx.serialization：保留生成的序列化器（如学习通协议模型）。
-keepattributes *Annotation*,InnerClasses
-keep,includedescriptorclasses class com.campushub.**$$serializer { *; }
-keepclassmembers class com.campushub.** {
    *** Companion;
}
-keepclasseswithmembers class com.campushub.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
