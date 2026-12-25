import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
    `maven-publish`
}

// The same inputs as ./build.sh: the JVM protocol modules under android/ and the session engine in engine/main.
val modules = listOf("core", "projection", "protocol-api", "protocol-iccoa", "transport-bluetooth", "transport-usb", "transport-wifi")
sourceSets {
    main { kotlin.setSrcDirs(modules.map { "../android/$it/src/main/kotlin" } + "main") }
    test { kotlin.setSrcDirs(modules.map { "../android/$it/src/test/kotlin" } + "test") }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        moduleName.set("carlinkpro_engine")
    }
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
    // Android supplies org.json. A desktop JVM app adds org.json:json itself.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.google.protobuf:protobuf-java:3.25.5")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.1")
}

tasks.test {
    useJUnit()
    maxParallelForks = 1 // The loopback peers use the protocol's fixed ports.
    testLogging {
        events("failed", "skipped")
        exceptionFormat = TestExceptionFormat.FULL
    }
}

publishing {
    publications {
        create<MavenPublication>("engine") {
            artifactId = "carlinkpro-engine"
            from(components["java"])
            pom {
                name.set("CarLinkPro engine")
                description.set("Experimental phone-side ICCOA (CarLink) protocol engine for the JVM and Android")
                url.set("https://github.com/hp8crn9vmd-code/carlinkpro")
                licenses { license { name.set("GPL-3.0-or-later"); url.set("https://www.gnu.org/licenses/gpl-3.0.txt") } }
                scm { url.set("https://github.com/hp8crn9vmd-code/carlinkpro") }
            }
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/hp8crn9vmd-code/carlinkpro")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
}
