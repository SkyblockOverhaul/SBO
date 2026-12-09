@file:CommonCode

package net.sbo.mod.utils.events.annotations

/**
 * Marks an `object` whose `init()` runs once when SBO starts.
 *
 * The data files and the event bus are ready by then.
 * Modules run in the order of their full class names. A module must not depend on another module having run.
 * The object needs a function `init()` without parameters that is not private. The build fails otherwise.
 *
 * ```kotlin
 * @SboModule
 * object MyFeature {
 *     fun init() {
 *         Register.command("sbomyfeature") { ... }
 *     }
 * }
 * ```
 *
 * See [net.sbo.mod.processor.SboEventProcessor] for the compile-time processor.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class SboModule
