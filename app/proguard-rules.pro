# Room 生成的实现类要保留
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# Compose 的规则由 AAR 自带，这里不重复
# ONNX Runtime 的 Java API 大量被 JNI C++ 侧反向调用（FindClass/GetMethodID/GetFieldID）：
# OnnxModelMetadata 的构造器、OnnxTensor/OrtSession$Result 的字段等，Java 侧看似"无人使用"。
# AAR 自带的 consumer 规则只保了 telemetry 几个类，不保核心 API。
# R8 一旦改名/剥掉这些成员，native 侧 GetMethodID 返回 null → ART JNI CheckJNI 直接 SIGABRT
# （v0.5.0 截图记账选图即闪退的根因，2026-12-17 真机 logcat 实锤）。
# 这类 native abort 无法被 Kotlin try/catch 捕获，唯一正解是整包 keep。
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# LiteRT-LM 的 Kotlin API 也会被 JNI C++ 侧反向调用；0.21.0 AAR 没有带 consumer 规则。
# 与 ONNX 同理：宁可整包保留，不能用运行时异常兜住 native abort。
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
-dontwarn com.google.ai.edge.litert.**
