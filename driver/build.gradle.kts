plugins { id("com.android.library") }
android {
    namespace = "com.dost.driver"
    compileSdk = 36
    defaultConfig { minSdk = 28 }
    packaging { jniLibs { useLegacyPackaging = true } }
}
dependencies {
    implementation(project(":core-contract"))
    implementation(files("libs/shizuku-api.jar", "libs/shizuku-aidl.jar", "libs/shizuku-provider.jar"))
}
