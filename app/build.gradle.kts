plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// رقم البناء: يأتي من CI (github.run_number) ويتزايد مع كل بناء، ويُستعمل لمقارنة الإصدارات في التحديث التلقائي.
val buildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1

android {
    namespace = "com.here.audiobridge"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.here.audiobridge"
        minSdk = 29 // AudioPlaybackCapture يتطلب Android 10 أو أحدث
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.2.$buildNumber"
        buildConfigField("int", "BUILD_NUMBER", "$buildNumber")
        ndk { abiFilters += "arm64-v8a" }
    }

    // مفتاح توقيع ثابت: بدونه يتغيّر التوقيع في كل بناء ولا يقبل أندرويد التثبيت فوق النسخة السابقة.
    signingConfigs {
        create("here") {
            storeFile = file("here-update.jks")
            storePassword = "hereaudio2026"
            keyAlias = "here"
            keyPassword = "hereaudio2026"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("here")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("here")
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
        aidl = true
        buildConfig = true
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")
}
