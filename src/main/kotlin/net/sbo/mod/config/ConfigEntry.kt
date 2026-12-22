/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import com.mojang.blaze3d.platform.InputConstants
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.EnumSet
import kotlin.reflect.KProperty
import kotlin.reflect.KProperty0
import kotlin.reflect.jvm.isAccessible
import net.sbo.weaveui.core.dsl.NodeBuilder

sealed interface ConfigElement

/** @property sharedByDefault whether Copy Code ticks this sub at first, set with `sharedByDefault` in its builder */
class Sub(
    val title: String,
    val description: String,
    val condition: () -> Boolean,
    val sharedByDefault: Boolean = true,
) : ConfigElement {
    /** Only subs with a title can be switched off, the others just separate. */
    val toggleable: Boolean get() = title.isNotEmpty()

    /** Off: switchable settings in it read as off and the settings screen hides them. */
    var enabled: Boolean = true
        private set

    internal val entries = mutableListOf<ConfigEntry<*>>()

    fun setEnabled(value: Boolean) {
        if (enabled == value || !toggleable) return
        notifyChanges(entries) { enabled = value }
    }
}

/**
 * Runs [change], then notifies the settings in [roots] and their transitive dependents whose effective values changed.
 */
internal fun notifyChanges(roots: Collection<ConfigEntry<*>>, change: () -> Unit) {
    val watched = LinkedHashSet<ConfigEntry<*>>()
    fun collect(entry: ConfigEntry<*>) {
        if (watched.add(entry)) entry.dependents.forEach(::collect)
    }
    roots.forEach(::collect)

    val callbacks = watched.map { it.captureChange() }
    change()
    for (entry in watched) entry.invalidate()
    callbacks.forEach { it() }
}

internal fun KProperty0<*>.configEntry(): ConfigEntry<*>? =
    apply { isAccessible = true }.getDelegate() as? ConfigEntry<*>

/** One setting that has to be in a certain state for another one to be usable. */
class Condition internal constructor(
    private val property: KProperty0<*>,
    /** Shown after the setting's name, e.g. "off", empty for plain "on". */
    val state: String,
    private val check: (Any?) -> Boolean,
) {
    private var resolved: ConfigEntry<*>? = null

    /** Looked up on first use since it can be declared further down, null while its category is still initializing. */
    val entry: ConfigEntry<*>?
        get() = resolved ?: property.configEntry()?.also { resolved = it }

    // Counts as met until the setting is found, so a read during init doesn't lock anything
    fun isMet(ignoreMasterToggle: Boolean): Boolean =
        entry?.let { check(if (ignoreMasterToggle) it.valueIgnoringMasterToggle() else it.get()) } != false
}

/** A group of [conditions] that all, or with [any] at least one, have to be met. */
class Requirement internal constructor(val conditions: List<Condition>, val any: Boolean) {
    fun isMet(ignoreMasterToggle: Boolean): Boolean {
        var index = 0
        while (index < conditions.size) {
            val conditionMet = conditions[index].isMet(ignoreMasterToggle)
            if (conditionMet == any) return any
            index++
        }
        return !any
    }
}

/**
 * @property panel only opens its panel with the settings under it, there is nothing to click on its tile
 * @property preview drawn above the panel, also for the settings under it
 */
class Button(
    val title: String,
    val description: String,
    val text: String?,
    val condition: () -> Boolean,
    val onClick: () -> Unit,
    val panel: Boolean = false,
    val preview: (NodeBuilder.() -> Unit)? = null,
) : ConfigElement

// The JSON keeps the layout ResourcefulConfig wrote (comments, version key), older files are converted by the config's migration
sealed class ConfigEntry<T>(
    val id: String,
    val default: T,
    val name: String,
    val description: String,
) : ConfigElement {

    /** The saved value, also while its [sub] is off. Features read [get] / the delegate instead. */
    var value: T = default
        private set
    var onChange: (T, T) -> Unit = { _, _ -> }

    internal var sub: Sub? = null
    internal var masterToggle: BooleanEntry? = null
    internal val disabledByMasterToggle: Boolean get() = masterToggle?.value == true

    /** The version that added the setting, from `since` in its builder; listed under What's New after updating. */
    var since: ModVersion? = null
        internal set

    /** From `warning` in its builder, the settings screen asks with it before turning the setting on or binding its key. */
    var warning: String? = null
        internal set

    /** From `risk` in its builder, replaces the ban line of the [warning] popup. */
    var risk: String? = null
        internal set

    /** From `caution` in its builder, shown in orange below the description. */
    var caution: String? = null
        internal set

    /** From `recommended` in its builder, on the Recommended page while it is off. */
    var recommended: Boolean = false
        internal set

    /** From `wip` in its builder, the settings screen marks it as work in progress. */
    var wip: Boolean = false
        internal set

    /** From `under` in its builder: the title of the panel in its group it is an option of. */
    var under: String? = null
        internal set

    var preview: (NodeBuilder.() -> Unit)? = null
        internal set

    /** From `depends(...)`, `dependsOff(...)` and `dependsAny(...)` in the entry's builder. */
    var requirements: List<Requirement> = emptyList()
        internal set

    /** Settings whose effective value can change when this entry changes. */
    internal val dependents = LinkedHashSet<ConfigEntry<*>>()

    internal fun linkRequirements() {
        if (this !is BooleanEntry) return
        var all = true
        for (requirement in requirements) for (condition in requirement.conditions) {
            val target = condition.entry
            if (target == null) all = false else target.dependents.add(this)
        }
        linked = all
        invalidate()
    }

    /** The settings screen ignores the master toggle so users can still edit settings while paused. */
    fun requirementsMet(ignoreMasterToggle: Boolean = false): Boolean {
        var index = 0
        while (index < requirements.size) {
            if (!requirements[index].isMet(ignoreMasterToggle)) return false
            index++
        }
        return true
    }

    internal open val effectiveValue: T get() = value

    internal open fun valueIgnoringMasterToggle(): T = effectiveValue

    /** Drops a kept [effectiveValue], called whenever something it follows from may have changed. */
    internal open fun invalidate() {}

    fun get(): T = effectiveValue

    fun set(newValue: T) {
        notifyChanges(listOf(this)) { value = newValue }
    }

    internal fun captureChange(): () -> Unit {
        val old = effectiveValue
        return {
            val new = effectiveValue
            if (!same(old, new)) onChange(old, new)
        }
    }

    fun reset() = set(default)

    operator fun getValue(thisRef: Any?, property: KProperty<*>): T = effectiveValue
    operator fun setValue(thisRef: Any?, property: KProperty<*>, newValue: T) = set(newValue)

    internal open fun same(a: T, b: T): Boolean = a == b

    /** Whether the saved value matches [default]. */
    internal fun isDefault(): Boolean = same(value, default)

    /** The value [json] loads after a reset, boxed so it can be null. Null when it is the same as now. */
    internal fun differentValue(json: JsonElement?): Changed<T>? {
        val target = json?.let(::parse) ?: default
        return if (same(value, target)) null else Changed(target)
    }

    /** A value that differs from the current one. */
    internal class Changed<T>(val value: T)

    internal abstract fun toJson(): JsonElement

    internal abstract fun parse(json: JsonElement): T?

    internal fun comments(): List<String> = listOfNotNull(description.takeIf { it.isNotEmpty() }) + typeComments()

    internal open fun typeComments(): List<String> = emptyList()
}

class BooleanEntry internal constructor(id: String, default: Boolean, name: String, description: String) :
    ConfigEntry<Boolean>(id, default, name, description) {

    // Some features read their setting for every frame or chunk, and a requirement chain makes that a walk over
    // several settings, so the result is kept until its own set, its sub switching or a setting it depends on
    // changing (all of these go through notifyChanges)
    @JvmField
    @Volatile
    internal var cache = UNKNOWN

    /** Every setting its requirements point at knows about this one, so a change there drops [cache]. */
    internal var linked = false

    /** Reads as on while the master toggle is on, see [TypeBuilder.inverted]. */
    internal var inverted = false

    override val effectiveValue: Boolean
        get() = readEffectiveValue()

    // EntriesBuilder makes this overload more specific than the erased ConfigEntry delegate getter.
    @Suppress("NOTHING_TO_INLINE", "UNUSED_PARAMETER")
    internal inline operator fun getValue(thisRef: EntriesBuilder, property: KProperty<*>): Boolean = readEffectiveValue()

    @Suppress("NOTHING_TO_INLINE")
    private inline fun readEffectiveValue(): Boolean {
        val cached = cache
        return if (cached == UNKNOWN) computeEffectiveValue() else cached == ON
    }

    internal fun computeEffectiveValue(): Boolean {
        val result = if (disabledByMasterToggle) inverted else activeValue(ignoreMasterToggle = false)
        if (linked) cache = if (result) ON else OFF
        return result
    }

    override fun valueIgnoringMasterToggle(): Boolean =
        activeValue(ignoreMasterToggle = true)

    private fun activeValue(ignoreMasterToggle: Boolean): Boolean =
        value && sub?.enabled != false && requirementsMet(ignoreMasterToggle)

    override fun invalidate() {
        cache = UNKNOWN
    }

    override fun toJson() = JsonPrimitive(value)
    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean

    private companion object {
        const val UNKNOWN = 0
        const val OFF = 1
        const val ON = 2
    }
}

class NumberEntry<T> internal constructor(
    id: String,
    default: T,
    name: String,
    description: String,
    val range: ClosedRange<T>?,
    val slider: Boolean,
    private val convert: (Number) -> T,
) : ConfigEntry<T>(id, default, name, description) where T : Number, T : Comparable<T> {

    override fun toJson() = JsonPrimitive(value)

    /** Sets [number] as this entry's own number type, so a caller does not need to know it. */
    fun setNumber(number: Number) = set(convert(number))

    // Out-of-range values are rejected (the old value stays), like ResourcefulConfig did.
    override fun parse(json: JsonElement): T? {
        val number = (json as? JsonPrimitive)?.takeIf { it.isNumber }?.asNumber ?: return null
        return convert(number).takeIf { range == null || it in range }
    }

    override fun typeComments(): List<String> {
        val range = range ?: return listOf("Type: " + typeName(default))
        // ResourcefulConfig used the system locale here ("0,5" in German); comments only, so a fixed one is fine.
        val format = DecimalFormat("0", DecimalFormatSymbols.getInstance(Locale.ROOT)).apply {
            isGroupingUsed = false
            maximumFractionDigits = 340
        }
        return listOf("Range: " + format.format(range.start.toDouble()) + " - " + format.format(range.endInclusive.toDouble()))
    }

    private fun typeName(value: Number) = when (value) {
        is Int -> "Integer"
        is Float -> "Float"
        is Double -> "Double"
        is Long -> "Long"
        else -> value.javaClass.simpleName
    }
}

// ARGB
class ColorEntry internal constructor(
    id: String,
    default: Int,
    name: String,
    description: String,
    val allowAlpha: Boolean,
    val presets: IntArray,
) : ConfigEntry<Int>(id, default, name, description) {

    override fun toJson() = JsonPrimitive(value)
    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isNumber }?.asNumber?.toInt()
    override fun typeComments() = listOf(if (allowAlpha) "[Color Format: RGBA]" else "[Color Format: RGB]")
}

class StringEntry internal constructor(id: String, default: String, name: String, description: String) :
    ConfigEntry<String>(id, default, name, description) {

    override fun toJson() = JsonPrimitive(value)
    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isString }?.asString
}

class Choice(val id: String, val label: String, val description: String = "")

/** An enum constant in a dropdown: the settings screen shows [label], [description] when hovered. */
interface Option {
    val label: String
    val description: String get() = ""

    /** Work in progress. The dropdown adds (WIP) to [label] and says so in front of [description]. */
    val wip: Boolean get() = false
}

/** Marks the constant that turns the feature off, see [isOff] and [nextOption]. */
@Target(AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class OffOption

private val offConstants = object : ClassValue<Set<String>>() {
    override fun computeValue(type: Class<*>): Set<String> =
        type.fields.asSequence().filter { it.isEnumConstant && it.isAnnotationPresent(OffOption::class.java) }.mapTo(HashSet()) { it.name }
}

// A constant with a body is a subclass of its enum
private val Enum<*>.enumClass: Class<*> get() = javaClass.let { if (it.isEnum) it else it.superclass }

/** True for the constant marked with [OffOption]. */
val Enum<*>.isOff: Boolean get() = name in offConstants[enumClass]

/** Text the dropdown shows for a WIP setting or option. */
const val WIP_NOTE = "Work in progress, not tested in game yet."

private val Enum<*>.isWip: Boolean get() = (this as? Option)?.wip == true

val Enum<*>.optionLabel: String
    get() = ((this as? Option)?.label ?: name.lowercase().replaceFirstChar { it.uppercase() }).let { if (isWip) "$it (WIP)" else it }

val Enum<*>.optionDescription: String
    get() = (this as? Option)?.description.orEmpty().let { if (isWip) "$WIP_NOTE $it".trim() else it }

/** The next constant, from the last one back to the first. The [OffOption] one is skipped, so cycling never turns a feature off. */
fun <E : Enum<E>> E.nextOption(): E {
    @Suppress("UNCHECKED_CAST")
    val cycle = (enumClass.enumConstants as Array<E>).filterNot { it.isOff }
    return cycle.getOrNull((cycle.indexOf(this) + 1) % cycle.size) ?: this
}

// A string out of options that can change while the game runs (e.g. files in a folder), shown as a dropdown.
// Ids that aren't an option (anymore) are kept, the code reading the entry picks the fallback.
class ChoiceEntry internal constructor(
    id: String,
    default: String,
    name: String,
    description: String,
    val options: () -> List<Choice>,
) : ConfigEntry<String>(id, default, name, description) {

    override fun toJson() = JsonPrimitive(value)
    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isString }?.asString
}

class StringsEntry internal constructor(id: String, default: Array<String>, name: String, description: String, val template: String? = null) :
    ConfigEntry<Array<String>>(id, default, name, description) {

    override fun same(a: Array<String>, b: Array<String>) = a.contentEquals(b)
    override fun toJson() = JsonArray().apply { value.forEach(::add) }

    override fun parse(json: JsonElement): Array<String>? {
        val array = json as? JsonArray ?: return null
        return array.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString }.toTypedArray()
    }
}

/**
 * A key or mouse button, saved by Minecraft's name for it ("key.keyboard.g", "key.mouse.4") like options.txt does, so
 * the same file works with GLFW and SDL key codes. Unbound while its [sub] is off or a requirement isn't met.
 *
 * @property menuOnly true for a key that only works in a menu, it can share its key with Minecraft's keys
 */
class KeybindEntry internal constructor(id: String, default: String, name: String, description: String, val menuOnly: Boolean) :
    ConfigEntry<String>(id, default, name, description) {

    /** The names of everything else bound to the same key, shown on the key in the settings screen. */
    var conflicts: () -> List<String> = { emptyList() }

    override val effectiveValue: String
        get() = activeValue(ignoreMasterToggle = false)

    override fun valueIgnoringMasterToggle(): String = activeValue(ignoreMasterToggle = true)

    private fun activeValue(ignoreMasterToggle: Boolean): String =
        if (sub?.enabled == false || !requirementsMet(ignoreMasterToggle)) UNBOUND else value

    override fun toJson() = JsonPrimitive(value)
    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isString }?.asString

    companion object {
        /** The saved name of no key. */
        val UNBOUND: String = InputConstants.UNKNOWN.name

        /** The key [name] stands for, [InputConstants.UNKNOWN] for unbound and names Minecraft doesn't know. */
        fun keyOf(name: String): InputConstants.Key =
            runCatching { InputConstants.getKey(name) }.getOrDefault(InputConstants.UNKNOWN)
    }
}

// Saved as the constant's name in lower case. Read ignoring case, so files from before (upper case names) load too.
private fun <E : Enum<E>> List<E>.byId(id: String) = firstOrNull { it.name.equals(id, ignoreCase = true) }

private fun Enum<*>.id() = name.lowercase()

// One constant of an enum, shown as a dropdown
class OptionEntry<E : Enum<E>> @PublishedApi internal constructor(
    id: String,
    default: E,
    name: String,
    description: String,
    val constants: List<E>,
) : ConfigEntry<E>(id, default, name, description) {

    override fun toJson() = JsonPrimitive(value.id())
    override fun parse(json: JsonElement) = (json as? JsonPrimitive)?.takeIf { it.isString }?.let { constants.byId(it.asString) }

    fun setName(name: String) {
        constants.byId(name)?.let(::set)
    }

    /** The [OffOption] constant, null when there is none. */
    val off: E? = constants.firstOrNull { it.isOff }

    override val effectiveValue: E
        get() = if (disabledByMasterToggle) off ?: value else valueIgnoringMasterToggle()

    override fun valueIgnoringMasterToggle(): E = if (sub?.enabled == false) off ?: value else value

    /** On is the default, or the first constant that isn't off when the default is off. */
    fun switchTo(on: Boolean) {
        val target = if (on) default.takeUnless { it.isOff } ?: constants.firstOrNull { !it.isOff } else off
        target?.let(::set)
    }

    override fun typeComments() = listOf("Valid Values: " + constants.joinToString { it.id() })
}

// Any number of constants of an enum, shown as a multi select, kept in the order of the enum
class OptionsEntry<E : Enum<E>> @PublishedApi internal constructor(
    id: String,
    default: EnumSet<E>,
    name: String,
    description: String,
    val constants: List<E>,
    private val enumClass: Class<E>,
) : ConfigEntry<Set<E>>(id, default, name, description) {

    override fun toJson() = JsonArray().apply { value.forEach { add(it.id()) } }

    // Unknown names (e.g. a removed warp) are dropped instead of rejecting the whole list
    override fun parse(json: JsonElement): Set<E>? {
        val array = json as? JsonArray ?: return null
        val ids = array.mapNotNull {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString?.uppercase()
        }.toHashSet()

        return constants.filterTo(EnumSet.noneOf(enumClass)) { it.name.uppercase() in ids }
    }

    fun setNames(names: Collection<String>) {
        val nameSet = names.toHashSet()
        set(constants.filterTo(EnumSet.noneOf(enumClass)) { it.name in nameSet })
    }

    override fun typeComments() = listOf("Valid Values: " + constants.joinToString { it.id() })
}
