plugins { id("com.android.application") }
android {
    namespace = "com.dost.app"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig {
        applicationId = "com.dost.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 4
        versionName = "0.1.0-m2.4"
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}
android { compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 } }
dependencies {
    implementation(project(":core-contract"))
    implementation(project(":policy"))
    implementation(project(":driver"))
    implementation(project(":protocol"))
    implementation(project(":app-ui"))
}
