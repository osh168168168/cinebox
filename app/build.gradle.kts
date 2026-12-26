import java.io.File

plugins {
    id("com.android.application") version "8.5.2"
    id("org.jetbrains.kotlin.android") version "1.9.24"
}

android {
    namespace = "com.cinebox.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.cinebox.tv"
        minSdk = 21
        targetSdk = 33
        versionCode = 41
        versionName = "1.9.17"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        create("release") {
            val keystorePath = System.getenv("CINEBOX_KEYSTORE_PATH")
                ?: "${System.getProperty("user.home")}/.cinebox/release.keystore"
            if (File(keystorePath).exists()) {
                storeFile = File(keystorePath)
                storePassword = System.getenv("CINEBOX_KEYSTORE_PASSWORD")
                    ?: "cinebox-release-2026"
                keyAlias = System.getenv("CINEBOX_KEY_ALIAS") ?: "cinebox"
                keyPassword = System.getenv("CINEBOX_KEY_PASSWORD")
                    ?: "cinebox-release-2026"
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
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
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.media3:media3-exoplayer:1.1.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.1.1")
    implementation("androidx.media3:media3-ui:1.1.1")
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.12.2")
    testImplementation("androidx.test:core:1.6.1")
}
