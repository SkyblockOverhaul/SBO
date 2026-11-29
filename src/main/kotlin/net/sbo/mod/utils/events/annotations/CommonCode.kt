@file:CommonCode

package net.sbo.mod.utils.events.annotations

/**
 * Marks a file that uses no Minecraft, Fabric or Minecraft bundled library classes.
 * The common project compiles marked files once. The version projects use that JAR and skip them.
 * A marked file that imports Minecraft fails the common build.
 */
@Target(AnnotationTarget.FILE)
@Retention(AnnotationRetention.SOURCE)
annotation class CommonCode
