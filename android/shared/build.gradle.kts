import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
}

/**
 * 跨平台共享层。
 *
 * 这里只放不依赖任何平台 API 的纯算法与数据结构：
 *  - Types.kt  文本块 / 识别结果 / 排版模式
 *  - Tbpu.kt   排版解析（原 Umi-OCR 的 line_preprocessing / paragraph_parse / gap_tree）
 *
 * 不放入本模块的东西：ONNX 推理、OpenCV 图像处理、二维码解码。
 * 这些各平台实现差异太大（Android 用 Java API，iOS 用 ObjC/Vision），强行统一反而更复杂。
 * 共享的边界划在"算法"这一层：拿到一堆带坐标的文本块之后怎么排成可读文本。
 */
kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    // Kotlin/Native 无法在非 macOS 主机上构建 Apple target，
    // Windows 上仅构建 Android 产物（CI 用 macOS runner，会自动启用下面这些）。
    val hostIsMac = System.getProperty("os.name").startsWith("Mac", ignoreCase = true)
    if (hostIsMac) {
        listOf(iosArm64(), iosSimulatorArm64(), iosX64()).forEach { target ->
            target.binaries.framework {
                baseName = "shared"
                isStatic = true
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            // 无第三方依赖：共享层刻意保持零依赖，便于在 iOS 上静态链接
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

android {
    namespace = "com.umiocr.shared"
    // 与 app 模块共用同一套覆盖参数，见 app/build.gradle.kts 的说明
    compileSdk = (project.findProperty("sdkApi") as String?)?.toInt() ?: 37
    buildToolsVersion = (project.findProperty("sdkBuildTools") as String?) ?: "36.0.0"

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
