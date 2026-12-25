import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The host side of the emulator tests: a head unit that the example app reaches through `adb reverse`.
// tools/emulator/run.sh starts it. It is never published.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

sourceSets {
    main { kotlin.setSrcDirs(listOf("src")) }
    test { kotlin.setSrcDirs(listOf("test")) }
}

application { mainClass.set("EmulatorTestKt") }

// The head unit reuses the engine tests' receiver side (authentication and RTSP), which is internal to them.
val engine = project(":engine")
val receiverSide = tasks.register<Jar>("receiverSideJar") {
    archiveBaseName.set("engine-tests")
    from(engine.the<SourceSetContainer>()["test"].output)
}

dependencies {
    implementation(project(":engine"))
    implementation(files(receiverSide))
    implementation("org.json:json:20240303")
    implementation("junit:junit:4.13.2")
    implementation("com.google.protobuf:protobuf-java:3.25.5")
}

tasks.compileKotlin {
    friendPaths.from(receiverSide, engine.layout.buildDirectory.dir("classes/kotlin/main"), engine.tasks.named("jar"))
}
