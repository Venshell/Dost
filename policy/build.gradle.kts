plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { jvmToolchain(17) }
dependencies { implementation(project(":core-contract")); testImplementation("junit:junit:4.13.2") }
tasks.withType<Test> { jvmArgs("-Djava.net.preferIPv4Stack=true") }
