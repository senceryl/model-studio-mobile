import java.util.Properties

plugins {
    id("com.android.application")
    jacoco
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

val ndkRelease = "29.0.14206865"
val emulatorCi = providers.gradleProperty("emulatorCi").orNull == "true"
val ptyAbi = if (emulatorCi) "x86_64" else "arm64-v8a"
val includeBundledAgy = providers.gradleProperty("includeBundledAgy").orNull?.equals("true", ignoreCase = true) == true

android {
    ndkVersion = ndkRelease
    namespace = "com.modelstudio.mobile"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "com.modelstudio.mobile"
        minSdk = 26
        // Embedded Termux and PRoot executables require the sideload target.
        targetSdk = 28
        versionCode = 64
        versionName = "7.0.0-dev.14"

        ndk { abiFilters += ptyAbi }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // A locally verified fixture can be supplied to the isolated ARM64 instrumentation APK.
    // It is never in the app source set or the distributed APK.
    providers.gradleProperty("deviceFixtures").orNull?.let { directory ->
        check(!emulatorCi && providers.gradleProperty("reviewBuild").orNull == "true")
        sourceSets.getByName("androidTest").assets.srcDir(file(directory))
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
            applicationIdSuffix = if (providers.gradleProperty("reviewBuild").orNull == "true") ".review" else ".debug"
        }
        release {
            if (canSign) signingConfig = signingConfigs.getByName("permanent")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    if (providers.gradleProperty("benchmark").orNull == "true") {
        buildTypes.create("benchmark") {
            initWith(buildTypes.getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".profile"
            isMinifyEnabled = false
            isShrinkResources = false
            isDebuggable = false
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
            all {
                // Prevent Turkish locale dotted/dotless-I bug in Conscrypt ("wındows-x86_64") under Robolectric on Windows
                it.jvmArgs("-Duser.language=en", "-Duser.country=US")
            }
        }
    }

    androidResources {
        noCompress += listOf("zip", "tgz")
        if (providers.gradleProperty("lightweight").orNull == "true") {
            ignoreAssetsPattern = "termux-bootstrap-aarch64.zip:ubuntu-arm64.tgz"
        }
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
                "**/libstudio_pty.so",
                "**/libstudio_guest.so",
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
    implementation(project(":engine"))
    implementation("androidx.profileinstaller:profileinstaller:1.4.0")
    implementation("io.github.rosemoe:editor:0.23.7")
    implementation("io.github.rosemoe:language-java:0.23.7")
    implementation("io.github.rosemoe:language-textmate:0.23.7")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    val composeBom = platform("androidx.compose:compose-bom:2025.05.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    testImplementation(composeBom)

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
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
}

// Build only project-owned helpers. Keep pinned upstream PRoot libraries as independent inputs.
// Never modify the supplied jniLibs directory during a build.
val buildFromSource = providers.gradleProperty("reproducible").orNull == "true"
val helperNames = if (emulatorCi || !buildFromSource) listOf("studio_pty", "studio_guest")
    else listOf("studio_pty", "studio_guest", "termux_sh", "xdg_open", "device_ctl")
val helperSet = if (buildFromSource) "source" else "default"
val nativeOutput = layout.buildDirectory.dir("generated/studio-native/$helperSet/$ptyAbi")
val importedLibs = layout.buildDirectory.dir("generated/studio-imports/$helperSet/$ptyAbi")
val sdkHome = androidComponents.sdkComponents.sdkDirectory
val prepareRuntimeLibs by tasks.registering(Sync::class) {
    from("src/main/jniLibs") {
        include("$ptyAbi/*.so")
        helperNames.forEach { exclude("**/lib$it.so") }
        if (!includeBundledAgy) exclude("**/libagy.so")
    }
    into(importedLibs)
}
val nativeHelpers = helperNames.map { name ->
    tasks.register<Exec>("buildNative_" + name) {
        val source = rootProject.file("native_helpers/$name.c")
        val dest = nativeOutput.get().file("$ptyAbi/lib$name.so").asFile
        inputs.property("abi", ptyAbi)
        inputs.property("ndk", ndkRelease)
        inputs.file(source)
        outputs.file(dest)
        doFirst {
            val windows = System.getProperty("os.name").startsWith("Windows")
            val host = if (windows) "windows" else if (System.getProperty("os.name").startsWith("Mac")) "darwin" else "linux"
            val clang = sdkHome.get().file("ndk/$ndkRelease/toolchains/llvm/prebuilt/$host-x86_64/bin/clang" +
                if (windows) ".exe" else "").asFile
            dest.parentFile.mkdirs()
            val platform = if (ptyAbi == "arm64-v8a") "aarch64" else "x86_64"
            commandLine(clang, "--target=$platform-linux-android26", "-fPIE", "-pie", "-O2",
                "-ffile-prefix-map=${rootProject.projectDir.absolutePath}=.", "-Wl,--build-id=sha1",
                "-Wl,-z,max-page-size=16384", "-Wall", "-Wextra", source, "-o", dest)
        }
    }
}
android.sourceSets["main"].jniLibs.setSrcDirs(listOf(nativeOutput, importedLibs))
androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) {
    if (emulatorCi) it.enable = false
}
tasks.named("preBuild").configure { dependsOn(prepareRuntimeLibs, nativeHelpers) }

jacoco { toolVersion = "0.8.13" }
val measureCoverage = providers.gradleProperty("coverage").orNull == "true"
tasks.withType<Test>().configureEach {
    extensions.configure<JacocoTaskExtension> {
        isEnabled = measureCoverage
        includes = listOf("com.modelstudio.mobile.*")
        isIncludeNoLocationClasses = true
    }
}
tasks.register<JacocoReport>("studioCoverage") {
    dependsOn("testDebugUnitTest")
    onlyIf { measureCoverage }
    executionData(layout.buildDirectory.file("jacoco/testDebugUnitTest.exec"))
    sourceDirectories.setFrom("src/main/java")
    classDirectories.setFrom(fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
        include("com/modelstudio/mobile/**")
        exclude("**/*\$\$serializer*", "**/ComposableSingletons*", "**/BuildConfig*")
    })
    reports { xml.required.set(true); html.required.set(true) }
}
