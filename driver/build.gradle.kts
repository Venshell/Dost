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
    // Assembly lives in :app, which implements every module; driver only
    // needs policy/protocol types to compile against, so they are not
    // packaged through the driver AAR.
    compileOnly(project(":policy"))
    compileOnly(project(":protocol"))
    implementation(files("libs/shizuku-api.jar", "libs/shizuku-aidl.jar", "libs/shizuku-provider.jar"))
    testImplementation("junit:junit:4.13.2")
}
