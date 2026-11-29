import org.gradle.api.JavaVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties

plugins {
    kotlin("jvm")
}

group = "net.sbo"
version = "1.0"

val rootProperties = Properties()
file("../gradle.properties").inputStream().use { rootProperties.load(it) }

repositories {
    mavenCentral()
}

dependencies {
    compileOnly("dev.detekt:detekt-api:${rootProperties.getProperty("detekt.version")}")
}

val ruleDirectory = layout.projectDirectory.asFile
val ruleInputs = files(fileTree("src/main"), "build.gradle.kts", "settings.gradle.kts", "../gradle.properties")

tasks.named<Jar>("jar") {
    // Detekt can retain a loaded plugin when a daemon sees the same JAR path on the next run.
    archiveClassifier.set(providers.provider {
        val digest = MessageDigest.getInstance("SHA-256")
        val fileDigest = MessageDigest.getInstance("SHA-256")
        ruleInputs.files.sortedBy { it.path }.forEach { file ->
            digest.update(file.relativeTo(ruleDirectory).invariantSeparatorsPath.toByteArray())
            digest.update(0.toByte())
            digest.update(fileDigest.digest(file.readBytes()))
        }
        HexFormat.of().formatHex(digest.digest(), 0, 8)
    })
}

tasks.withType<KotlinJvmCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.fromTarget(JavaVersion.current().majorVersion))
}
