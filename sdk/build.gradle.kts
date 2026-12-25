import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

// Keep Gradle output apart from sdk/build, which ./sdk/build.sh uses.
layout.buildDirectory.set(file("build/gradle"))

android {
    namespace = "carlinkpro.sdk"
    compileSdk = 35
    defaultConfig { minSdk = 29 }
    // The same inputs as ./device.sh and ./sdk/build.sh: the Android transports, their adapters and the SDK API.
    sourceSets["main"].apply {
        java.setSrcDirs(listOf("bluetooth", "usb", "wifi").map { "../device/android/transport-$it/src/main/kotlin" } +
            listOf("../engine/device", "src"))
        manifest.srcFile("gradle/AndroidManifest.xml")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
        moduleName = "carlinkpro_android"
    }
    publishing { singleVariant("release") { withSourcesJar() } }
}

dependencies {
    api(project(":engine"))
}

// The Android adapters are part of the engine and use its internal API, as -Xfriend-paths does in ./device.sh.
val engine = project(":engine")
tasks.withType<KotlinCompile>().configureEach {
    friendPaths.from(engine.layout.buildDirectory.dir("classes/kotlin/main"), engine.tasks.named("jar"))
}

publishing {
    publications {
        create<MavenPublication>("sdk") {
            artifactId = "carlinkpro-sdk"
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("CarLinkPro Android SDK")
                description.set("Experimental: projects an Android app's screen and audio to an ICCOA (CarLink) head unit")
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
