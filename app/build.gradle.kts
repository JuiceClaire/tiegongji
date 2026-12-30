import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.tiegongji88"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tiegongji88"
        minSdk = 26
        targetSdk = 36
        versionCode = 12
        versionName = "0.7.4"
    }

    // 只保留中文资源，砍掉上百种语言
    androidResources {
        localeFilters += listOf("zh")
    }

    buildFeatures {
        compose = true
        // 版本号等信息给设置页读（BuildConfig.VERSION_NAME）
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // 个人自用：release 也用 debug 签名，保证能直接安装。
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // 只保留 arm64-v8a：目标机是骁龙7+ Gen2，砍掉其它架构能省一半 OCR 库体积
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a")
            isUniversalApk = true
        }
    }

    // ONNX 模型不压缩：省安装时的解压拷贝开销，读取也更快
    androidResources {
        noCompress += "onnx"
    }

    packaging {
        resources.excludes += setOf(
            "/META-INF/{AL2.0,LGPL2.1}",
            "/META-INF/LICENSE*",
            "/META-INF/NOTICE*",
            "DebugProbesKt.bin",
            "kotlin-tooling-metadata.json",
        )
    }

    lint {
        warningsAsErrors = false
        abortOnError = false
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2g"
            }
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Room 的 schema 导出，方便以后升级数据库时写迁移
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // 截图识字：PP-OCRv4 mobile 三件套（模型内置 assets，约 16MB）+ ONNX Runtime 推理。
    // 引擎移植自拾账（MIT），识别质量比 ML Kit 中文好一档（小字/负号/店名）。纯离线。
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    // 本地文本大模型：Qwen3.5-0.8B_mixed48_h1024.litertlm 由用户通过系统文件选择器导入，不联网。
    // 0.21.0 的 AAR manifest 声明 minSdk 24，与本项目 minSdk 26 兼容。
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.21.0") {
        // 我们加载本地导入的 .litertlm，不使用 Play AI 动态投递。
        // 排掉 ai-delivery 可避免把 play-services / WorkManager / 前台服务权限带进纯离线 APK。
        exclude(group = "com.google.android.play", module = "ai-delivery")
    }

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    // 安卓的 org.json 在纯 JVM 单测里是空壳，补一个真实实现（只在测试用，不进 apk）
    testImplementation("org.json:json:20240303")
}