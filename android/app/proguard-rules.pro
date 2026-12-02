# ONNX Runtime：JNI 通过类名反射查找，需整体保留
-keep class ai.onnxruntime.** { *; }
-keepclassmembers class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# OpenCV Java 绑定
-keep class org.opencv.** { *; }
-dontwarn org.opencv.**

# ZXing
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# Compose 运行时不需要额外规则，AGP 会合并库自带 consumer rules

# 测试库引用的编译期注解，运行期不存在
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn kotlinx.coroutines.debug.**

# 仪器测试在 app 进程内运行，需要 tracing
-keep class androidx.tracing.** { *; }
