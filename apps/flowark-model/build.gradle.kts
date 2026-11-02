plugins {
    `java-library`
    `maven-publish`
}

group = "com.flowark"
version = "0.1.0-SNAPSHOT"

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(21)) }
}

repositories { mavenCentral() }

dependencies {
    api(libs.jackson.annotations)
    api(libs.jakarta.validation.api)

    testImplementation(platform(libs.junit.bom))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation(libs.assertj)
    testImplementation(libs.jackson.databind)
    testImplementation(libs.jackson.jsr310)
    testImplementation(libs.hibernate.validator)
    testRuntimeOnly("org.glassfish.expressly:expressly:5.0.0")
}

tasks.test { useJUnitPlatform() }

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "flowark-model"
            from(components["java"])
        }
    }
}
