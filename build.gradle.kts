plugins {
    alias(libs.plugins.spotbugs) apply false
}

// Static analysis shared by the Java modules: Checkstyle (lint), SpotBugs + Find Security Bugs (bugs, security).
subprojects {
    apply(plugin = "checkstyle")
    apply(plugin = "com.github.spotbugs")

    configure<CheckstyleExtension> {
        toolVersion = "10.17.0"
        configFile = rootProject.file("config/checkstyle/checkstyle.xml")
        isIgnoreFailures = false
        maxWarnings = 0
    }

    configure<com.github.spotbugs.snom.SpotBugsExtension> {
        toolVersion.set("4.8.6")
        effort.set(com.github.spotbugs.snom.Effort.MAX)
        reportLevel.set(com.github.spotbugs.snom.Confidence.MEDIUM)
        excludeFilter.set(rootProject.file("config/spotbugs/exclude.xml"))
        ignoreFailures.set(false)
    }

    dependencies {
        add("spotbugsPlugins", "com.h3xstream.findsecbugs:findsecbugs-plugin:1.13.0")
    }
}
