pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = "Dost"
include(":core-contract", ":policy", ":driver", ":protocol", ":app-ui", ":app")
