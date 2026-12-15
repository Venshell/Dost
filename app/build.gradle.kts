plugins { id("com.android.application") }
android {
    namespace = "com.dost.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.dost.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-m1"
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(project(":policy"))
    implementation(project(":driver"))
    implementation(project(":protocol"))
    implementation(project(":app-ui"))
}
