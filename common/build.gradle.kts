import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.CompileUsingKotlinDaemon
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilerExecutionStrategy
import java.util.Properties

plugins {
    kotlin("jvm")
}

apply(from = file("../build-logic/kotlin-compiler.gradle"))

group = "net.sbo"

repositories {
    mavenCentral()
}

val sboProperties = Properties().apply {
    file("../gradle.properties").inputStream().use { load(it) }
}
fun sboProperty(name: String): String = providers.gradleProperty(name).getOrElse(sboProperties.getProperty(name))

version = sboProperty("mod.version")

val kotlinLanguageVersion = KotlinVersion.fromVersion(sboProperty("kotlin.language.version"))
// The same JAR runs under every Minecraft target, so honor the oldest Java release SBO supports.
val javaRelease = sboProperties.stringPropertyNames().filter { it.startsWith("java.version.") }
    .minOf { sboProperty(it).toInt() }

dependencies {
    // Use the same compile-time stdlib as the Fabric builds, without exporting a runtime dependency.
    compileOnly(kotlin("stdlib", sboProperty("kotlin.version")))
}

java {
    sourceCompatibility = JavaVersion.toVersion(javaRelease)
    targetCompatibility = JavaVersion.toVersion(javaRelease)
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(javaRelease)
}

// Included builds do not inherit the enclosing build's gradle.properties.
tasks.withType<CompileUsingKotlinDaemon>().configureEach {
    compilerExecutionStrategy.set(KotlinCompilerExecutionStrategy.valueOf(
        sboProperty("kotlin.compiler.execution.strategy").uppercase().replace('-', '_')
    ))
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.fromTarget(javaRelease.toString()))
        freeCompilerArgs.add("-Xjdk-release=$javaRelease")
        apiVersion.set(kotlinLanguageVersion)
        languageVersion.set(kotlinLanguageVersion)
    }
}
