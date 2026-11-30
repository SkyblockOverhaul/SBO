pluginManagement {
    val kotlinVersion = file("../gradle.properties")
        .readLines()
        .first { it.startsWith("kotlin.version=") }
        .substringAfter('=')

    plugins {
        id("org.jetbrains.kotlin.jvm") version kotlinVersion
    }
}

rootProject.name = "sbo-detekt-rules"
