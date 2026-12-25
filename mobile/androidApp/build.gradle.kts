import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "io.github.falconts50.urn.mobile"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig {
        applicationId = "io.github.falconts50.urn.mobile"
        minSdk = 26
        targetSdk = 36
        versionCode = 4
        versionName = "0.1.1"
    }
    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
}

dependencies {
    implementation(project(":sharedUi"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core)
}
