# 仪器测试 APK 压缩时的编译期注解缺失告警
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.junit.**
-keep class androidx.test.** { *; }
-keep class org.junit.** { *; }
-keep class com.umiocr.mobile.** { *; }
-keep class androidx.tracing.** { *; }
-dontwarn androidx.tracing.**
-keep class androidx.lifecycle.** { *; }
-keep class androidx.annotation.** { *; }
# 测试 APK 体积无关紧要，整体保留以避免逐类追踪
-keep class kotlin.** { *; }
-dontwarn kotlin.**
-dontshrink
