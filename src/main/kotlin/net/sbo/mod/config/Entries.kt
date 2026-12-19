/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

import kotlin.reflect.KProperty
import kotlin.reflect.KProperty0
import java.util.EnumSet
import net.sbo.weaveui.core.dsl.NodeBuilder

fun <T> Collection<T>.asList(): List<T> =
    this as? List<T> ?: toList()

open class EntriesBuilder {

    private val ids = mutableSetOf<String>()
    internal val elements = mutableListOf<ConfigElement>()
    private var currentSub: Sub? = null

    val subs: List<Sub> get() = elements.asSequence().filterIsInstance<Sub>().filter { it.toggleable }.toList()

    internal fun add(element: ConfigElement) {
        if (element is ConfigEntry<*>) {
            require(element.id.isNotEmpty()) { "Entry id cannot be empty" }
            require('.' !in element.id) { "Entry id ${element.id} cannot contain '.'" }
            require(ids.add(element.id)) { "Entry with id ${element.id} already exists" }
            currentSub?.let {
                element.sub = it
                it.entries += element
            }
        }
        if (element is Sub) currentSub = element.takeIf { it.toggleable }
        elements += element
    }

    fun boolean(value: Boolean, builder: TypeBuilder.() -> Unit = {}) =
        EntryProvider(null, ::TypeBuilder, builder) { id, b -> BooleanEntry(id, value, b.name, b.description) }

    fun int(value: Int, builder: NumberBuilder<Int>.() -> Unit = {}) = number(value, Number::toInt, builder)
    fun long(value: Long, builder: NumberBuilder<Long>.() -> Unit = {}) = number(value, Number::toLong, builder)
    fun float(value: Float, builder: NumberBuilder<Float>.() -> Unit = {}) = number(value, Number::toFloat, builder)
    fun double(value: Double, builder: NumberBuilder<Double>.() -> Unit = {}) = number(value, Number::toDouble, builder)

    private fun <T> number(value: T, convert: (Number) -> T, builder: NumberBuilder<T>.() -> Unit)
        where T : Number, T : Comparable<T> =
        EntryProvider(null, { NumberBuilder(it) }, builder) { id, b ->
            NumberEntry(id, value, b.name, b.description, b.range, b.slider, convert)
        }

    fun color(value: Int, builder: ColorBuilder.() -> Unit = {}) =
        EntryProvider(null, ::ColorBuilder, builder) { id, b -> ColorEntry(id, value, b.name, b.description, b.allowAlpha, b.presets) }

    fun string(value: String, builder: TypeBuilder.() -> Unit = {}) =
        EntryProvider(null, ::TypeBuilder, builder) { id, b -> StringEntry(id, value, b.name, b.description) }

    /** A key or mouse button, [default] is Minecraft's name for it ("key.keyboard.1"), unbound when left out. */
    fun keybind(default: String = KeybindEntry.UNBOUND, builder: KeybindBuilder.() -> Unit = {}) =
        EntryProvider(null, ::KeybindBuilder, builder) { id, b -> KeybindEntry(id, default, b.name, b.description, b.menuOnly) }

    fun choice(value: String, builder: ChoiceBuilder.() -> Unit = {}) =
        EntryProvider(null, ::ChoiceBuilder, builder) { id, b -> ChoiceEntry(id, value, b.name, b.description, b.options) }

    fun strings(vararg value: String, builder: StringsBuilder.() -> Unit = {}) =
        EntryProvider(null, ::StringsBuilder, builder) { id, b -> StringsEntry(id, arrayOf(*value), b.name, b.description, b.template) }

    /** One constant of [E], options show the [Option] label and description. */
    inline fun <reified E : Enum<E>> option(value: E, noinline builder: TypeBuilder.() -> Unit = {}) =
        EntryProvider(null, ::TypeBuilder, builder) { id, b -> OptionEntry(id, value, b.name, b.description, enumValues<E>().toList()) }

    /** Any number of constants of [E], [value] is the default selection. */
    inline fun <reified E : Enum<E>> options(vararg value: E, noinline builder: TypeBuilder.() -> Unit = {}) =
        EntryProvider(null, ::TypeBuilder, builder) { id, b -> OptionsEntry(id, EnumSet.noneOf(E::class.java).apply { addAll(value.toSet()) }, b.name, b.description, enumValues<E>().toList(), E::class.java) }

    inline fun <reified E : Enum<E>> options(
        value: Collection<E>,
        noinline builder: TypeBuilder.() -> Unit = {},
    ) = EntryProvider(null, ::TypeBuilder, builder) { id, b ->
        OptionsEntry(id, EnumSet.noneOf(E::class.java).apply { addAll(value) }, b.name, b.description, enumValues<E>().asList(), E::class.java)
    }

    fun button(builder: ButtonBuilder.() -> Unit) {
        val button = ButtonBuilder().apply(builder)
        add(Button(button.title, button.description, button.text, button.condition, button.callback))
    }

    /**
     * A feature that only opens a panel: a tile with [title] and no control, its panel shows [description] and the
     * settings with `under` set to [title]. A [preview] is drawn above the panel.
     */
    fun panel(title: String, description: String, preview: (NodeBuilder.() -> Unit)? = null) {
        add(Button(title, description, null, { true }, {}, panel = true, preview = preview))
    }

    fun sub(builder: SubBuilder.() -> Unit) {
        val sub = SubBuilder().apply(builder)
        add(Sub(sub.title, sub.description, sub.condition, sub.sharedByDefault))
    }

    fun <T, E : ConfigEntry<T>> observable(entry: ConfigDelegateProvider<T, E>, onChange: (T, T) -> Unit) =
        ObservableEntry(entry, onChange)

    companion object {
        // Kept from ResourcefulConfigKt so the existing categories compile unchanged
        fun literal(value: String): String = value
    }
}

interface ConfigDelegateProvider<T, out E : ConfigEntry<T>> {
    operator fun provideDelegate(entries: EntriesBuilder, prop: KProperty<*>): E
}

class EntryProvider<T, B : TypeBuilder, E : ConfigEntry<T>> @PublishedApi internal constructor(
    private val id: String?,
    private val builderFactory: (String) -> B,
    private val builder: B.() -> Unit,
    private val create: (String, B) -> E,
) : ConfigDelegateProvider<T, E> {

    override operator fun provideDelegate(entries: EntriesBuilder, prop: KProperty<*>): E {
        val id = id ?: prop.name
        val built = builderFactory(id).apply(builder)
        val entry = create(id, built)
        entry.requirements = built.requirements
        entry.warning = built.warning
        entry.risk = built.risk
        entry.caution = built.caution
        entry.recommended = built.recommended
        entry.wip = built.wip
        entry.under = built.under
        entry.preview = built.preview
        if (entry is BooleanEntry) entry.inverted = built.inverted
        entry.since = built.since?.let { requireNotNull(ModVersion.parse(it)) { "Setting $id has an invalid since version: $it" } }
        entries.add(entry)
        return entry
    }
}

// Also called when the file is loaded
class ObservableEntry<T, E : ConfigEntry<T>>(
    private val entry: ConfigDelegateProvider<T, E>,
    private val onChange: (T, T) -> Unit,
) : ConfigDelegateProvider<T, E> {

    override operator fun provideDelegate(entries: EntriesBuilder, prop: KProperty<*>): E =
        entry.provideDelegate(entries, prop).also { it.onChange = onChange }
}

open class TypeBuilder(val id: String) {
    var name: String = id
    var description: String = ""

    /** The mod version that adds the setting ("0.7.2-beta.2"), it is listed under What's New for players updating to it. */
    var since: String? = null

    /** Shown in a popup the player has to accept before the setting is turned on or its key is bound. Null: no popup. */
    var warning: String? = null

    /**
     * The last line of the [warning] popup, for a setting that is risky for another reason than a ban. Null: "SBO does
     * not guarantee that you won't get banned for using it."
     */
    var risk: String? = null

    /** Shown in orange with a warning icon below the description. For a setting that can do harm while it is on. */
    var caution: String? = null

    /** An on/off setting everyone should use, listed on the Recommended page of the settings while it is off. */
    var recommended: Boolean = false

    /** Work in progress: the settings screen marks the setting with a WIP badge. */
    var wip: Boolean = false

    /** The title of a [panel] in the same group. The setting is then an option in that panel. */
    var under: String? = null

    /**
     * Drawn in the settings screen above the panel of the setting. The options of the setting show it too. Several
     * settings can share one preview.
     */
    var preview: (NodeBuilder.() -> Unit)? = null

    /**
     * For an on/off setting whose on state stops something, like Disable Achievements. Toggle Everything Off then reads
     * it as on instead of off.
     */
    var inverted: Boolean = false

    internal var requirements: List<Requirement> = emptyList()

    // Until a requirement is met an on/off setting reads as off, and the settings screen locks the row and links the requirement

    /** Only usable while all of [settings] are on: `depends(::lootshareDisplay, ::lootshareMessage)`. */
    fun depends(vararg settings: KProperty0<Boolean>) = addRequirement(settings.map(::on), any = false)

    /** Only usable while all of [settings] are off: `dependsOff(::dynamicWaypointOpacity)`. */
    fun dependsOff(vararg settings: KProperty0<Boolean>) = addRequirement(settings.map { state(it, "off") { on -> !on } }, any = false)

    /** Only usable while at least one of [settings] is on: `dependsAny(::guessAndBurrowLine, ::inqLine)`. */
    fun dependsAny(vararg settings: KProperty0<Boolean>) = addRequirement(settings.map(::on), any = true)

    /** For settings that aren't on/off: `depends(state(::waypointOpacity, "above 0") { it > 0 })`, an option with an [OffOption] uses [notOff]. */
    fun depends(vararg conditions: Condition) = addRequirement(conditions.toList(), any = false)

    /** At least one of [conditions] has to be met, they can mix [state] and [on]. */
    fun dependsAny(vararg conditions: Condition) = addRequirement(conditions.toList(), any = true)

    /** [setting] has to pass [check], [state] is shown after its name in the settings screen. */
    @Suppress("UNCHECKED_CAST")
    fun <T> state(setting: KProperty0<T>, state: String, check: (T) -> Boolean) = Condition(setting, state) { check(it as T) }

    fun on(setting: KProperty0<Boolean>) = state(setting, "") { it }

    /** [setting] isn't on its [OffOption] constant: `depends(notOff(::lootTracker))`. */
    fun <E : Enum<E>> notOff(setting: KProperty0<E>) = state(setting, "on") { !it.isOff }

    private fun addRequirement(conditions: List<Condition>, any: Boolean) {
        requirements = requirements + Requirement(conditions, any)
    }
}

class NumberBuilder<T>(id: String) : TypeBuilder(id) where T : Number, T : Comparable<T> {
    var range: ClosedRange<T>? = null
    var slider: Boolean = false
}

class ColorBuilder(id: String) : TypeBuilder(id) {
    var allowAlpha: Boolean = false
    var presets: IntArray = intArrayOf()
}

class KeybindBuilder(id: String) : TypeBuilder(id) {
    /** True for a key that only works in a menu, it can share its key with Minecraft's keys then. */
    var menuOnly: Boolean = false
}

class StringsBuilder(id: String) : TypeBuilder(id) {
    /** Text the settings screen can put into the field with its template button, one line per entry. Null: no button. */
    var template: String? = null
}

class ChoiceBuilder(id: String) : TypeBuilder(id) {
    /** Read every time the settings screen shows the entry, so the options can change while the game runs. */
    var options: () -> List<Choice> = { emptyList() }
}

class ButtonBuilder {
    var title: String = ""
    var description: String = ""
    var text: String? = null
    var condition: () -> Boolean = { true }
    internal var callback: () -> Unit = {}

    fun onClick(callback: () -> Unit) {
        this.callback = callback
    }
}

class SubBuilder {
    var title: String = ""
    var description: String = ""
    var condition: () -> Boolean = { true }

    /** Whether Copy Code ticks this sub at first. Off for settings that are personal rather than a play style. */
    var sharedByDefault: Boolean = true
}
