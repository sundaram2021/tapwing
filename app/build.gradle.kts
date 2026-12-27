plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.sundaram2021.tapwing"
    compileSdk = 36

    buildFeatures { buildConfig = true }

    defaultConfig {
        applicationId = "io.github.sundaram2021.tapwing"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "0.6.0"
        buildConfigField("boolean", "SCREEN_CONTROL", "true")
        testInstrumentationRunner = "io.github.sundaram2021.tapwing.DeviceChecks"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        create("control") {
            initWith(getByName("release"))
            applicationIdSuffix = ".control"
            versionNameSuffix = "-control"
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += "release"
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".floating"
            versionNameSuffix = "-float"
            buildConfigField("boolean", "SCREEN_CONTROL", "false")
            signingConfig = signingConfigs.getByName("debug")
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}
