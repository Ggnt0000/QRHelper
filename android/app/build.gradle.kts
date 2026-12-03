import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

/**
 * 签名信息从 keystore.properties 读取，不写死在构建脚本里。
 *
 * 原因：这个仓库会推到 GitHub。把口令和密钥路径写进 build.gradle.kts，
 * 等于把签名凭证公开——任何人都能签出看起来"来自你"的安装包。
 * keystore.properties 与 .jks 都在 .gitignore 里，只存在于本机。
 */
val keystoreFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystoreFile.exists()) {
        keystoreFile.inputStream().use { load(it) }
    }
}
val hasSigning = keystoreFile.exists() && keystoreProps.getProperty("storePassword") != null

/*
 * 编译用 SDK 版本可被命令行覆盖：-PsdkApi=35 -PsdkBuildTools=35.0.0
 *
 * 本机装的是 Android 17 预览版（platforms/android-37），默认就用它；
 * 但公开的 SDK 仓库里还没有 android-37，CI 上装不到，所以 GitHub Actions
 * 会显式传 35 —— 应用并没有用到 API 36/37 的任何特性，降级编译完全等价。
 */
val sdkApi = (project.findProperty("sdkApi") as String?)?.toInt() ?: 37
val sdkBuildTools = (project.findProperty("sdkBuildTools") as String?) ?: "36.0.0"

android {
    namespace = "com.umiocr.mobile"
    compileSdk = sdkApi
    buildToolsVersion = sdkBuildTools

    defaultConfig {
        applicationId = "com.umiocr.mobile"
        minSdk = 24
        targetSdk = 34
        versionCode = 5
        versionName = "1.2.1"
        ndk {
            when {
                project.hasProperty("emu") -> abiFilters += "x86_64"
                project.hasProperty("arm64") -> abiFilters += "arm64-v8a"
                else -> abiFilters += listOf("arm64-v8a", "armeabi-v7a")
            }
        }
        vectorDrawables { useSupportLibrary = true }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        create("release") {
            if (hasSigning) {
                storeFile = file(keystoreProps.getProperty("storeFile") ?: "umi-release.jks")
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias") ?: "umiocr"
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            testProguardFile("proguard-test-rules.pro")
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isMinifyEnabled = false
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true

    }
    androidResources {
        noCompress += listOf("onnx", "txt")
    }
    packaging {
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/DEPENDENCIES")
        }
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.19.2")
    implementation("com.google.zxing:core:3.5.3")
    // 条码识别主引擎：bundled 版本模型随包分发，不依赖 Google Play 服务（华为可用）
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    val camerax = "1.3.4"
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    // 仅测试用：旧 OpenCV 实现作为回归比对的基准答案，不进正式包
    androidTestImplementation("org.opencv:opencv:4.11.0")
    testImplementation("junit:junit:4.13.2")
}
