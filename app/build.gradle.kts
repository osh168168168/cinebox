import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

/**
 * 固定签名证书
 * ---------------------------------------------------------------
 * 为保证「跨版本覆盖升级」不被系统拒绝（INSTALL_FAILED_UPDATE_INCOMPATIBLE），
 * 所有安装包必须用同一张证书签名。证书与密码不进仓库，来源优先级：
 *   1. keystore.properties（本地私有文件，已在 .gitignore 中排除）
 *   2. 环境变量（CI 由 GitHub Actions Secrets 注入）
 * 两者都没有时退回 Android 默认 debug 证书，仅用于本地临时验证。
 */
val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

fun signingValue(propKey: String, envKey: String): String? {
    val fromProp = keystoreProps.getProperty(propKey)?.trim()
    if (!fromProp.isNullOrEmpty()) return fromProp
    val fromEnv = System.getenv(envKey)?.trim()
    return if (!fromEnv.isNullOrEmpty()) fromEnv else null
}

val fixedStoreFile = signingValue("storeFile", "CINEBOX_STORE_FILE")
val fixedStorePassword = signingValue("storePassword", "CINEBOX_STORE_PASSWORD")
val fixedKeyAlias = signingValue("keyAlias", "CINEBOX_KEY_ALIAS")
val fixedKeyPassword = signingValue("keyPassword", "CINEBOX_KEY_PASSWORD")
val hasFixedSigning = !fixedStoreFile.isNullOrEmpty() &&
        !fixedStorePassword.isNullOrEmpty() &&
        !fixedKeyAlias.isNullOrEmpty() &&
        !fixedKeyPassword.isNullOrEmpty()

android {
    namespace = "com.cinebox.tv"
    compileSdk = 33

    defaultConfig {
        applicationId = "com.cinebox.tv"
        minSdk = 21
        targetSdk = 33
        versionCode = 37
        versionName = "1.9.13"
    }

    signingConfigs {
        if (hasFixedSigning) {
            create("fixed") {
                val raw = fixedStoreFile!!
                storeFile = if (File(raw).isAbsolute) File(raw) else rootProject.file(raw)
                storePassword = fixedStorePassword
                keyAlias = fixedKeyAlias
                keyPassword = fixedKeyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // 发版走 debug 变体，同样用固定证书，保证签名恒定
            signingConfig = if (hasFixedSigning) {
                signingConfigs.getByName("fixed")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (hasFixedSigning) {
                signingConfigs.getByName("fixed")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }

    buildFeatures {
        viewBinding = false
    }
}

dependencies {
    implementation("androidx.media3:media3-exoplayer:1.1.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.1.1")
    implementation("androidx.media3:media3-ui:1.1.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.work:work-runtime:2.7.1")
    implementation("com.google.zxing:core:3.5.2")

    testImplementation("junit:junit:4.13.2")
}
