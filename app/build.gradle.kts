plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.duocore.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.duocore.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    }
    // 双核心 AAR 体积大，按 ABI 分包，手机装 arm64 包即可
    splits {
        abi {
            isEnable = true
            reset()
            // Xray 官方 Android 二进制只有 arm64 与 amd64
            include("arm64-v8a", "x86_64")
            isUniversalApk = false
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // Xray 二进制要作为子进程执行，必须在安装时解压到 nativeLibraryDir，
        // 不能留在 APK 里直接映射（否则 exec 报 Permission denied / No such file）
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    // 双核心 AAR 不进 git，由 CI 按锁定版本下载并校验 SHA256 后放到 app/libs，
    // 本地构建同样先跑 scripts/fetch-cores.sh。见 README「内核」。
    implementation(files("libs/libbox.aar")) // sing-box 1.14.10 (singbox-android/libbox)
    implementation(files("libs/hev-socks5-tunnel.aar")) // hev 2.21.0，Xray 的 TUN 转发
    // Xray 本体是 jniLibs/<abi>/libxray.so 子进程，见 scripts/fetch-cores.sh

    testImplementation(libs.junit)
}
