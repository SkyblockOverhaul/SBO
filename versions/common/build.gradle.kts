import dev.detekt.gradle.Detekt
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

plugins {
    kotlin("jvm")
    id("dev.detekt") apply false
}

apply(from = rootProject.file("build-logic/kotlin-compiler.gradle"))

group = "net.sbo"
version = property("mod.version").toString()


repositories {
    mavenCentral()
}

@Suppress("UNCHECKED_CAST")
val commonCodeFiles = rootProject.extra["commonCodeFiles"] as Set<String>
val kotlinLanguageVersion = KotlinVersion.fromVersion(property("kotlin.language.version").toString())
// The same JAR runs under every Minecraft target, so honor the oldest Java release SBO supports.
val javaRelease = providers.gradlePropertiesPrefixedBy("java.version.").get().values.minOf(String::toInt)

dependencies {
    // Fabric Language Kotlin provides the runtime stdlib.
    compileOnly(kotlin("stdlib", property("kotlin.version").toString()))
}

java {
    sourceCompatibility = JavaVersion.toVersion(javaRelease)
    targetCompatibility = JavaVersion.toVersion(javaRelease)
}

// The marked files stay in src/main/kotlin. They are fed to the compile task only, not to a source set, so the IDE keeps them in the version module.
val sharedSources = rootProject.files(commonCodeFiles.map { "src/main/kotlin/$it" })
tasks.named<KotlinJvmCompile>("compileKotlin") {
    setSource(sharedSources)
}

if (providers.gradleProperty("enableDetekt").map(String::toBoolean).getOrElse(false)) {
    apply(plugin = "dev.detekt")
    apply(from = layout.settingsDirectory.file("build-logic/detekt.gradle"))
    tasks.named<Detekt>("detektMain") {
        setSource(sharedSources)
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(javaRelease.toString()))
        freeCompilerArgs.add("-Xjdk-release=$javaRelease")
        apiVersion.set(kotlinLanguageVersion)
        languageVersion.set(kotlinLanguageVersion)
        moduleName.set("sbo-common")
    }
}
