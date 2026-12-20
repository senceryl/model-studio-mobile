import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val signingProperties = Properties().apply {
    rootProject.file("signing.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun signingValue(name: String) = providers.environmentVariable(name).orNull ?: signingProperties.getProperty(name)
val signingKey = file(signingValue("AGY_KEYSTORE_FILE") ?: "antigravity-signing.jks")
val canSign = signingKey.isFile && listOf("AGY_KEYSTORE_PASS", "AGY_KEY_PASS", "AGY_KEY_ALIAS")
    .all { !signingValue(it).isNullOrBlank() }

val includeBundledAgy = providers.gradleProperty("includeBundledAgy").orNull?.equals("true", ignoreCase = true) == true

android {
    namespace = "com.antigravity.mobile"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.modelstudio.mobile"
        minSdk = 26
        targetSdk = 28
        versionCode = 47
        versionName = "6.7.2"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (canSign) create("permanent") {
            storeFile = signingKey
            storePassword = signingValue("AGY_KEYSTORE_PASS")
            keyAlias = signingValue("AGY_KEY_ALIAS")
            keyPassword = signingValue("AGY_KEY_PASS")
        }
    }

    lint {
        // This sideload-only build runs the unpacked Termux toolchain from app data.
        // Keep the Play target requirement visible without blocking direct APK distribution.
        warning += "ExpiredTargetSdkVersion"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            if (canSign) signingConfig = signingConfigs.getByName("permanent")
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

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    androidResources {
        noCompress += listOf("zip", "tgz")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
            if (!includeBundledAgy) {
                excludes += "**/libagy.so"
            }
            keepDebugSymbols += setOf(
                "**/libagy.so",
                "**/libxdg_open.so",
                "**/libdevice_ctl.so",
                "**/libproot.so",
                "**/libproot_loader.so",
                "**/libtalloc.so",
                "**/libandroid-shmem.so",
                "**/libtermux_sh.so",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.browser:browser:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    // Shizuku SDK for non-root ADB-level privileges (file edit, screen control, pm install)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
}
