plugins {
    id("com.android.application") version "8.7.3" apply false
    id("com.android.library") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.20" apply false
    id("org.jetbrains.kotlin.jvm") version "2.1.20" apply false
    // Fails `check` when the public API differs from engine/api and sdk/api. Update them with ./gradlew apiDump.
    id("org.jetbrains.kotlinx.binary-compatibility-validator") version "0.17.0"
}

apiValidation {
    ignoredProjects += listOf("example", "headunit")
}

allprojects {
    // JitPack builds a tag with its own coordinates (com.github.<owner>.<repo>); everywhere else carlinkpro.
    val jitpack = System.getenv("JITPACK") == "true"
    group = if (jitpack) "${System.getenv("GROUP")}.${System.getenv("ARTIFACT")}" else "carlinkpro"
    version = if (jitpack) System.getenv("VERSION") else providers.gradleProperty("VERSION_NAME").get()
}
