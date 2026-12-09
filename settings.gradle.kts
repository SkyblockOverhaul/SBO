import java.nio.file.Files

pluginManagement {
    includeBuild("build-logic")

    val kotlinVersion = providers.gradleProperty("kotlin.version").get()
    val detektVersion = providers.gradleProperty("detekt.version").get()
    val preprocessorVersion = providers.gradleProperty("preprocessor.version").get()

    plugins {
        id("org.jetbrains.kotlin.jvm") version kotlinVersion
        id("org.jetbrains.kotlin.plugin.serialization") version kotlinVersion
        id("com.replaymod.preprocess-root") version preprocessorVersion
        id("dev.detekt") version detektVersion
    }

    repositories {
        gradlePluginPortal()

        exclusiveContent {
            forRepository {
                maven("https://maven.fabricmc.net")
            }

            filter {
                includeGroupByRegex("net\\.fabricmc(\\..*)?")
            }
        }

        exclusiveContent {
            forRepository {
                maven("https://jitpack.io")
            }

            filter {
                includeGroupByRegex("com\\.github\\.replaymod(\\..*)?")
            }
        }
    }

    resolutionStrategy {
        eachPlugin {
            if (requested.id.id == "com.replaymod.preprocess-root") {
                useModule("com.github.replaymod:preprocessor:$preprocessorVersion")
            }
        }
    }
}

if (providers.gradleProperty("enableDetekt").map(String::toBoolean).getOrElse(false)) {
    includeBuild("detekt-rules")
}

rootProject.name = "SBO"
rootProject.buildFileName = "root.gradle.kts"

include("event-processor")
include(":sbo-common")
project(":sbo-common").projectDir = file("versions/common")

listOf(
    "26.2-fabric",
    "26.3-fabric"
).forEach { version ->
    include(":$version")
    project(":$version").apply {
        projectDir = file("versions/$version")
        // A clean checkout can lack a version directory when it has no version-specific files.
        Files.createDirectories(projectDir.toPath())
        buildFileName = "../../build.gradle.kts"
    }
}

// GuiLib (web-style UI library) lives in its own repository. It normally comes from the SkyblockOverhaul Maven repo;
// when ../SBO-GuiLib is checked out it is built from source instead (composite build). Disable with -Pguilib.local=false.
val guiLibDir = file("../SBO-GuiLib")
if (guiLibDir.isDirectory && providers.gradleProperty("guilib.local").orNull != "false") {
    includeBuild(guiLibDir) {
        dependencySubstitution {
            substitute(module("net.sbo:guilib-26.2-fabric")).using(project(":26.2-fabric"))
            substitute(module("net.sbo:guilib-26.3-fabric")).using(project(":26.3-fabric"))
        }
    }
}
