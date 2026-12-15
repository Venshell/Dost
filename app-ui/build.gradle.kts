plugins { id("com.android.library"); id("org.jetbrains.kotlin.android") }
android { namespace = "com.dost.ui"; compileSdk = 36; defaultConfig { minSdk = 28 } }
dependencies { implementation(project(":core-contract")) }
