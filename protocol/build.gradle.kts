plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }
android { namespace = "com.dost.protocol"; compileSdk = 36
    buildToolsVersion = "36.0.0"; defaultConfig { minSdk = 28 } }
android { compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 } }
dependencies { implementation(project(":core-contract")) }
