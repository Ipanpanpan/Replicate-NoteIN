import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val engine = providers.gradleProperty("officeEngineDir")
    .map { rootProject.file(it) }
    .orElse(layout.projectDirectory.dir("engine").asFile)
val engineProperties = engine.get().resolve("engine.properties")

android {
    namespace = "app.penaringan.converter"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.penaringan.converter"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets.named("main") {
        java.srcDirs(rootProject.file("office-contract"), engine.get().resolve("java"))
        assets.srcDir(engine.get().resolve("assets"))
        jniLibs.srcDir(engine.get().resolve("jniLibs"))
    }
    packaging {
        // LibreOffice locates its libraries through the application's native library directory.
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += "**/*.so"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

val checkEngine = tasks.register("checkOfficeEngine") {
    doLast {
        check(engineProperties.isFile) { "Prepare a LibreOfficeKit runtime with tools/slide-engine/stage-engine.py first." }
        check(engine.get().resolve("assets/program/versionrc").isFile)
        check(engine.get().resolve("java/org/libreoffice/kit/Office.java").isFile)
        check(engine.get().resolve("jniLibs").listFiles()?.any { it.resolve("liblo-native-code.so").isFile } == true)
    }
}

tasks.named("preBuild") { dependsOn(checkEngine) }
val checkReleaseEngine = tasks.register("checkReleaseEngine") {
    dependsOn(checkEngine)
    doLast {
        val metadata = Properties().apply { engineProperties.inputStream().use(::load) }
        check(metadata.getProperty("version") == "26.8.3.1" && metadata.getProperty("hardened") == "true") {
            "A release must use the hardened 26.8.3.1 source build. The diagnostic runtime is debug-only."
        }
        check(engine.get().resolve("jniLibs/arm64-v8a/liblo-native-code.so").isFile) {
            "The Redmi tablet release requires arm64-v8a."
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(checkReleaseEngine) }
