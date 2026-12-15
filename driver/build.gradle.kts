plugins { id("com.android.library") }
android {
    namespace = "com.dost.driver"
    compileSdk = 36
    buildToolsVersion = "36.0.0"
    defaultConfig { minSdk = 28 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(project(":policy"))
    implementation(project(":protocol"))
    implementation(files("libs/shizuku-api.jar", "libs/shizuku-aidl.jar", "libs/shizuku-provider.jar"))
}
