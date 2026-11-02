pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

rootProject.name = "flowark"

include(":apps:flowark-model", ":apps:flowark-api-service")
