pluginManagement {
    val rootProperties = file("../gradle.properties").readLines()
    fun versionOf(name: String): String = providers.gradleProperty(name).orNull
        ?: rootProperties.first { it.startsWith("$name=") }.substringAfter('=')

    plugins {
        id("org.jetbrains.kotlin.jvm") version versionOf("kotlin.version")
    }
}

rootProject.name = "sbo-common"
