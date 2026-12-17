import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    base
}

val versionPropsFile = rootProject.file("version.properties")
val versionProps = Properties().apply {
    if (versionPropsFile.exists()) {
        versionPropsFile.inputStream().use { load(it) }
    }
}

val versionMajor = (versionProps.getProperty("versionMajor") ?: "1").toIntOrNull() ?: 1
val versionMinor = (versionProps.getProperty("versionMinor") ?: "0").toIntOrNull() ?: 0
val propVersionCode = (versionProps.getProperty("versionCode") ?: "1").toIntOrNull() ?: 1
val resolvedVersionCode = System.getenv("APP_VERSION_CODE")?.toIntOrNull() ?: propVersionCode
val resolvedVersionName = System.getenv("APP_VERSION_NAME")?.takeIf { it.isNotBlank() }
    ?: "$versionMajor.$versionMinor.$resolvedVersionCode"

base {
    archivesName.set("StatusCraft-Studio-v$resolvedVersionName")
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) {
        keystorePropsFile.inputStream().use { load(it) }
    }
}

android {
    namespace = "dev.statuscraft.oneui9"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.statuscraft.oneui9"
        minSdk = 33
        targetSdk = 37
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
    }

    signingConfigs {
        create("release") {
            val storePath = System.getenv("KEYSTORE_PATH")
                ?: keystoreProps.getProperty("storeFile")
            val storePass = System.getenv("KEYSTORE_PASSWORD")
                ?: keystoreProps.getProperty("storePassword")
            val alias = System.getenv("KEY_ALIAS")
                ?: keystoreProps.getProperty("keyAlias")
            val pass = System.getenv("KEY_PASSWORD")
                ?: keystoreProps.getProperty("keyPassword")

            if (!storePath.isNullOrBlank() && rootProject.file(storePath).exists()) {
                storeFile = rootProject.file(storePath)
                storePassword = storePass
                keyAlias = alias
                keyPassword = pass
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            val releaseConfig = signingConfigs.getByName("release")
            signingConfig = if (releaseConfig.storeFile?.exists() == true) {
                releaseConfig
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}

val bumpLocalBuildVersion by tasks.registering {
    doLast {
        if (System.getenv("CI").isNullOrBlank() && System.getenv("APP_VERSION_CODE").isNullOrBlank()) {
            val nextCode = resolvedVersionCode + 1
            val updated = Properties().apply {
                setProperty("versionMajor", versionMajor.toString())
                setProperty("versionMinor", versionMinor.toString())
                setProperty("versionCode", nextCode.toString())
            }
            versionPropsFile.outputStream().use {
                updated.store(it, "Auto-incremented by StatusCraft Studio after build v$resolvedVersionName")
            }
            println("StatusCraft Studio: next local build version set to $versionMajor.$versionMinor.$nextCode (versionCode=$nextCode)")
        }
    }
}

tasks.configureEach {
    if (name == "assembleRelease" || name == "assembleDebug") {
        finalizedBy(bumpLocalBuildVersion)
    }
}
