@file:CommonCode

package net.sbo.mod.utils.data

import net.sbo.mod.utils.events.annotations.CommonCode
/**
 * Marks a field as a persistent data file.
 * Used by reflection-based autoloading in DataManager.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FIELD)
annotation class DataField(val fileName: String)
