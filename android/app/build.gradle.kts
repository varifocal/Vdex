plugins {
    id("com.android.application")
    id("kotlin-android")
    // Vdex UI and Book shell are built with Jetpack Compose Material 3 Expressive.
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseEnvironment = mutableMapOf<String, String>()
val environmentFile = rootProject.file("../.env")
if (environmentFile.exists()) {
    environmentFile.readLines().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isNotEmpty() && !line.startsWith("#") && line.contains('=')) {
            val separator = line.indexOf('=')
            releaseEnvironment[line.substring(0, separator).trim()] =
                line.substring(separator + 1).trim().removeSurrounding("\"").removeSurrounding("'")
        }
    }
}

fun releaseValue(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: releaseEnvironment[name]?.takeIf { it.isNotBlank() }

val releaseKeystore = releaseValue("DEXTOP_KEYSTORE_FILE")
val releaseAlias = releaseValue("DEXTOP_KEY_ALIAS")
val releaseStorePassword = releaseValue("DEXTOP_STORE_PASSWORD")
val releaseKeyPassword = releaseValue("DEXTOP_KEY_PASSWORD")
val castReceiverAppId = releaseValue("DEXTOP_CAST_RECEIVER_APP_ID") ?: "BABD4047"
val releaseKeystoreFile = releaseKeystore?.let { rootProject.file("../$it") }
val releaseSigningReady = listOf(
    releaseKeystore, releaseAlias, releaseStorePassword, releaseKeyPassword
).all { !it.isNullOrBlank() } && releaseKeystoreFile != null &&
    releaseKeystoreFile.exists() && releaseKeystoreFile.length() > 0L

val vdexVersionCode = (project.findProperty("vdexVersionCode") as String?)?.toIntOrNull() ?: 50

android {
    namespace = "moe.n4tsu.dextop"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    defaultConfig {
        applicationId = "com.varifocal.vdex"
        // Desktop windows and task descriptions require Android 13 or later.
        minSdk = 33
        targetSdk = 36
        versionCode = vdexVersionCode
        versionName = "1.0-public"
        resourceConfigurations += listOf("en")
        buildConfigField("String", "CAST_RECEIVER_APP_ID", "\"$castReceiverAppId\"")
        buildConfigField("boolean", "EMBEDDED_STELLAR", "true")

        ndk {
            val devAbi = (project.findProperty("vdexDevAbi") as String?)?.trim()
            if (!devAbi.isNullOrEmpty()) {
                abiFilters += devAbi
            } else {
                abiFilters += "arm64-v8a"
            }
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-Wall", "-Wextra", "-Werror=return-type")
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("github") {
            dimension = "distribution"
            buildConfigField("String", "DISTRIBUTION_CHANNEL", "\"github\"")
            buildConfigField("boolean", "EMBEDDED_STELLAR", "true")
        }
        create("play") {
            dimension = "distribution"
            applicationId = "com.varifocal.vdex.play"
            buildConfigField("String", "DISTRIBUTION_CHANNEL", "\"play\"")
            buildConfigField("boolean", "EMBEDDED_STELLAR", "true")
        }
    }

    buildFeatures {
        buildConfig = true
        aidl = true
        compose = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                val uiAudit = System.getProperty("vdex.ui.audit") ?: "false"
                it.systemProperty("vdex.ui.audit", uiAudit)
                if (uiAudit == "true") {
                    it.outputs.upToDateWhen { false }
                }
                // Conscrypt and Robolectric's native graphics runtime ship no linux-aarch64 binaries.
                val osName = System.getProperty("os.name").orEmpty()
                val osArch = System.getProperty("os.arch").orEmpty()
                if (osName.startsWith("Linux", ignoreCase = true) && osArch == "aarch64") {
                    it.systemProperty("robolectric.conscryptMode", "OFF")
                    if (uiAudit != "true") {
                        it.exclude("**/BookUiAuditScreenshotTest.class")
                    }
                }
            }
        }
    }

    packaging {
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        release {
            if (releaseSigningReady) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
                "proguard-strip-logs.pro",
            )
            // Native code writes nothing to logcat either (see cpp/dextop_no_log.h).
            externalNativeBuild { cmake { arguments += "-DDEXTOP_STRIP_LOGS=ON" } }
        }
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.jniLibs.excludes.addAll(
            listOf(
                "lib/armeabi-v7a/**",
                "lib/x86/**",
                "lib/x86_64/**"
            )
        )
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation("androidx.window:window:1.5.1")
    implementation("androidx.appcompat:appcompat:1.7.1")
    // Material 3 Expressive (MaterialExpressiveTheme, floating toolbar, MaterialShapes) for Vdex.
    implementation("androidx.compose.material3:material3:1.5.0-alpha18")
    implementation("com.google.android.gms:play-services-cast-framework:21.5.0")
    implementation("androidx.media3:media3-muxer:1.10.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    testImplementation(kotlin("test"))
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.10.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.10.0")
}

tasks.configureEach {
    if (name in setOf(
            "packageGithubRelease",
            "bundleGithubRelease",
            "packagePlayRelease",
            "bundlePlayRelease"
        )) {
        doFirst {
            if (!releaseSigningReady) {
                throw GradleException(
                    "Release signing is not configured. Copy .env.example to .env and set DEXTOP_* values."
                )
            }
        }
    }
}
