plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.dost.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.dost.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 27
        versionName = "0.1.0-m3.21"
    }
    buildFeatures { compose = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core-contract"))
    implementation(project(":policy"))
    implementation(project(":driver"))
    implementation(project(":protocol"))
    // Brings Compose (material3/ui) and activity-compose via api().
    implementation(project(":app-ui"))
}
