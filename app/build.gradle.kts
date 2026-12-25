plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.aiquota"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.aiquota"
        minSdk = 26
        targetSdk = 35
        // GitHub Actions 每次編譯的編號當版本號，新版才能覆蓋舊版
        val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = buildNumber
        versionName = "1.$buildNumber"
        // App 內「檢查更新」要查詢的 GitHub repository
        val repo = System.getenv("GITHUB_REPOSITORY") ?: "bohonglue/ai-quota"
        buildConfigField("String", "UPDATE_REPO", "\"$repo\"")
    }

    // 簽章金鑰不放在程式碼裡（repository 是公開的）。
    // GitHub Actions 會從 Secrets 還原金鑰並用環境變數傳進來；
    // 沒有金鑰時改用 Android 預設的 debug 金鑰。
    val releaseKeystore = System.getenv("AIQUOTA_KEYSTORE_FILE")?.let { file(it) }
    signingConfigs {
        if (releaseKeystore != null && releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("AIQUOTA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AIQUOTA_KEY_ALIAS") ?: "aiquota"
                keyPassword = System.getenv("AIQUOTA_KEY_PASSWORD") ?: System.getenv("AIQUOTA_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")

    implementation("androidx.glance:glance-appwidget:1.1.1")
    implementation("androidx.glance:glance-material3:1.1.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
