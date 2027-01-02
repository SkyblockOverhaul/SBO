/*
 * Copyright 2026 Saotzuri and SkyblockOverhaul contributors
 * Licensed under the Apache License, Version 2.0
 * See LICENSE in the project root.
 */

package net.sbo.mod.config

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import net.sbo.mod.utils.data.FileAccessWarnings
import net.sbo.mod.utils.data.preserveOriginal
import net.sbo.mod.utils.data.readObject
import net.sbo.mod.utils.data.retryFileAccess
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.reflect.KProperty0

open class Category(val id: String) : EntriesBuilder() {

    open val name: String get() = id
    open val description: String get() = ""

    /** The heading the category sits under in the settings sidebar, like Diana. Empty for none. */
    open val section: String get() = ""

    /** Whether Copy Code ticks this category at first. Off for settings that are personal rather than a play style. */
    open val sharedByDefault: Boolean get() = true

    internal val categories = LinkedHashMap<String, Category>()

    fun <T : Category> category(category: T): T {
        require(category.id !in categories) { "Category with id ${category.id} already exists" }
        categories[category.id] = category
        return category
    }

    val entries: List<ConfigEntry<*>> get() = elements.filterIsInstance<ConfigEntry<*>>()
    val children: Collection<Category> get() = categories.values

    internal var invalidEntries = false
        private set

    // Missing, unknown or invalid values leave the entry as it is
    open fun load(json: JsonObject) {
        invalidEntries = false
        // Before the entries, so their change listeners already see the right substate
        val disabledSubs = json.get(DISABLED_SUBS_KEY)
        if (disabledSubs is JsonArray) {
            val disabled = disabledSubs.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString }
            if (disabled.size != disabledSubs.size()) invalidEntries = true
            subs.forEach { it.setEnabled(it.title !in disabled) }
        } else if (disabledSubs != null) invalidEntries = true
        for (entry in entries) {
            val data = json.get(entry.id) ?: continue
            if (!entry.load(data)) {
                invalidEntries = true
                logger.warn("Invalid value for config entry {}: {}", entry.id, data)
            }
        }
        for ((id, category) in categories) {
            val child = json.get(id) ?: continue
            if (child is JsonObject) category.load(child)
            if (child !is JsonObject || category.invalidEntries) invalidEntries = true
        }
    }

    // Every category object exists by now, so requirements on other categories resolve too
    internal fun linkRequirements() {
        entries.forEach { it.linkRequirements() }
        categories.values.forEach { it.linkRequirements() }
    }

    /** Every saved value (also of switched off subs) as plain JSON without comments, sub categories nested by id. */
    fun values(): JsonObject = JsonObject().also { out ->
        val disabled = subs.filterNot { it.enabled }
        if (disabled.isNotEmpty()) out.add(DISABLED_SUBS_KEY, JsonArray().apply { disabled.forEach { add(it.title) } })
        entries.forEach { out.add(it.id, it.toJson()) }
        categories.forEach { (id, category) -> out.add(id, category.values()) }
    }

    /** Only the values that differ from the defaults, nested like [values], for short settings codes. */
    fun changed(): JsonObject = JsonObject().also { out ->
        val disabled = subs.filterNot { it.enabled }
        if (disabled.isNotEmpty()) out.add(DISABLED_SUBS_KEY, JsonArray().apply { disabled.forEach { add(it.title) } })
        entries.filterNot { it.isDefault() }.forEach { out.add(it.id, it.toJson()) }
        categories.forEach { (id, category) -> category.changed().takeIf { it.size() > 0 }?.let { out.add(id, it) } }
    }

    /**
     * What loading [json] would change. Loading resets every setting first. So a setting or sub missing in [json]
     * compares with its default.
     */
    internal fun diff(json: JsonObject?): List<SettingChange> {
        val disabled = (json?.get(DISABLED_SUBS_KEY) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString }?.toSet().orEmpty()
        val subChanges = subs.filter { it.toggleable }.mapNotNull { sub ->
            val target = sub.title !in disabled
            SettingChange(this, sub, sub.enabled, target).takeIf { target != sub.enabled }
        }
        val entryChanges = entries.mapNotNull { entry ->
            entry.differentValue(json?.get(entry.id))?.let { SettingChange(this, entry, entry.value, it.value) }
        }
        return subChanges + entryChanges + categories.flatMap { (id, category) -> category.diff(json?.get(id) as? JsonObject) }
    }

    /**
     * The pieces these settings split into for sharing and loading only some of them. Every category gives one for its
     * settings outside titled subs and one per titled sub. Sub categories follow with their own pieces.
     */
    fun parts(path: List<String> = emptyList()): List<SettingsPart> {
        val own = buildList {
            if (entries.any { it.sub?.toggleable != true }) add(SettingsPart(this@Category, path, null))
            subs.filter { it.toggleable && it.entries.isNotEmpty() }.forEach { add(SettingsPart(this@Category, path, it)) }
        }
        return own + categories.flatMap { (id, child) -> child.parts(path + id) }
    }

    internal fun resetAll() {
        subs.forEach { it.setEnabled(true) }
        entries.forEach { it.reset() }
        categories.values.forEach { it.resetAll() }
    }

    internal fun write(out: StringBuilder, indentation: Int, extra: List<Pair<String, Pair<String, JsonElement>>> = emptyList()) {
        val disabledSubs = if (subs.isEmpty()) emptyList() else listOf(
            DISABLED_SUBS_KEY to (DISABLED_SUBS_COMMENT to JsonArray().apply { subs.filterNot { it.enabled }.forEach { add(it.title) } })
        )
        val members = (extra + disabledSubs).map { (key, value) -> Triple(key, listOf(value.first), value.second.toString()) } +
            entries.map { Triple(it.id, it.comments(), it.toJson().toString(indentation + 1)) } +
            categories.map { (id, category) -> Triple(id, emptyList(), StringBuilder().also { category.write(it, indentation + 1) }.toString()) }
        writeObject(out, indentation, members)
    }

    companion object {
        internal val logger = LoggerFactory.getLogger("sbo-config")

        internal const val DISABLED_SUBS_KEY = "sbo:disabledSubs"
        private const val DISABLED_SUBS_COMMENT = "Subs switched off in the settings, their on/off settings count as off."
    }
}

/**
 * One setting or sub that loading a saved config changes.
 *
 * @property category the category the setting is in
 * @property element the [ConfigEntry] or [Sub]
 * @property from the value now. For a sub this is whether it is on.
 * @property to the value after loading
 */
class SettingChange(val category: Category, val element: ConfigElement, val from: Any?, val to: Any?)

/**
 * A piece of the settings that can be shared or loaded on its own.
 *
 * @property path the ids of the sub categories from the config down to [category]. Empty for the config itself.
 * @property sub the titled sub of the piece. Null stands for the settings of [category] outside titled subs.
 */
class SettingsPart(val category: Category, val path: List<String>, val sub: Sub?) {
    /** Names the piece in a settings code. */
    val key: String get() = path.joinToString("/") + "|" + sub?.title.orEmpty()

    /** Whether [entry] belongs to this piece. */
    fun owns(entry: ConfigEntry<*>): Boolean = if (sub == null) entry.sub?.toggleable != true else entry.sub === sub
}

/** The object at [path] below this one. Missing objects are added when [create] is true. */
internal fun JsonObject.objectAt(path: List<String>, create: Boolean): JsonObject? = path.fold(this as JsonObject?) { parent, id ->
    parent?.get(id) as? JsonObject ?: if (create && parent != null) JsonObject().also { parent.add(id, it) } else null
}

private fun JsonObject.disabledSubs(): MutableSet<String> = (get(Category.DISABLED_SUBS_KEY) as? JsonArray)
    ?.mapNotNullTo(LinkedHashSet()) { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString } ?: LinkedHashSet()

open class Config(val file: String) : Category(file) {

    open val version: Int get() = 0

    /** The schema used to write compact codes for this config, null when string keys should be used. */
    open val codeSchema: CodeSchema? get() = null

    /** All schemas this config can decode, keyed by [CodeSchema.id]. */
    open val codeSchemas: Map<Int, CodeSchema> get() = codeSchema?.let { mapOf(it.id to it) }.orEmpty()

    internal fun useMasterToggle(setting: KProperty0<Boolean>) {
        val toggle = requireNotNull(setting.configEntry() as? BooleanEntry)
        fun attach(category: Category) {
            for (entry in category.entries) {
                if (entry !== toggle && switchable(entry)) {
                    entry.masterToggle = toggle
                    toggle.dependents.add(entry)
                    entry.invalidate()
                }
            }
            category.children.forEach(::attach)
        }
        attach(this)
    }

    private var configDir: Path? = null
    private val path: Path get() = checkNotNull(configDir) { "Config $file was never loaded" }.resolve("$file.jsonc")

    private val backup: Path get() = path.resolveSibling("${path.fileName}.bak")

    /** Whether the file was there when it was last loaded, false for a new installation. */
    var existed: Boolean = false
        private set

    @Volatile
    internal var writesBlocked = false
        private set
    private var skipBackup = false

    private class Snapshot(val path: Path, val text: String, val preset: Path?)

    private val writer = Executors.newSingleThreadExecutor { Thread(it, "SBO config saves").apply { isDaemon = true } }

    @Volatile
    private var latest: Snapshot? = null

    /** After a denial saves try once without waiting until access returns. This keeps [flush] short. */
    private var saveDenied = false
    private var autosaveDenied = false

    fun load(configDir: Path) {
        this.configDir = configDir
        linkRequirements()
        writesBlocked = true
        flush()
        skipBackup = false
        saveDenied = false
        autosaveDenied = false
        existed = !Files.notExists(path)
        try {
            if (existed) {
                val text = try {
                    retryFileAccess { Files.readString(path) }
                } catch (_: CharacterCodingException) {
                    ""
                }
                try {
                    load(parse(text))
                    if (invalidEntries) {
                        retryFileAccess { preserveOriginal(path) }
                        skipBackup = true
                    }
                } catch (e: RuntimeException) {
                    logger.warn("Cannot load $path, checking the last good settings", e)
                    retryFileAccess { preserveOriginal(path) }
                    resetAll()
                    val saved = read(backup) ?: readObject(text, comments = true) {}
                    runCatching { load(saved) }.onFailure {
                        logger.warn("Could not restore settings for $path", it)
                        resetAll()
                    }
                    // Never rotate the broken file into the last good backup.
                    skipBackup = true
                }
            }
            writesBlocked = false
            save(autosave = false)
        } catch (e: AccessDeniedException) {
            FileAccessWarnings.shared.report(path, e)
        } catch (e: IOException) {
            logger.error("Leaving $path untouched for this session", e)
        }
    }

    private fun read(file: Path): JsonObject? =
        if (Files.notExists(file)) null
        else runCatching { parse(retryFileAccess { Files.readString(file) }) }.onFailure {
            if (it is AccessDeniedException) FileAccessWarnings.shared.report(file, it)
            else logger.error("Could not read {}", file, it)
        }.getOrNull()

    // Only a parse failure allows recovery. If the file is inaccessible, abort the write.
    private fun preserveIfBroken(file: Path): Boolean {
        try {
            parse(Files.readString(file))
            return false
        } catch (_: CharacterCodingException) {
            preserveOriginal(file)
        } catch (_: RuntimeException) {
            preserveOriginal(file)
        }
        return true
    }

    fun reload() {
        load(checkNotNull(configDir) { "Config $file was never loaded" })
    }

    /** Loads the settings of another folder (another Minecraft account): what its file does not have is the default. */
    fun loadFrom(configDir: Path) {
        resetAll()
        load(configDir)
    }

    /** The name of the saved config that every change also goes to, null for none. */
    var autosaveTo: () -> String? = { null }

    /**
     * Takes the settings as they are now and writes them on a background thread. Call [flush] before anything else
     * touches the files. After [close] the calling thread writes.
     */
    @Synchronized
    fun save(autosave: Boolean = true) {
        if (writesBlocked) return
        val preset = if (autosave) autosaveTo()?.let { savedDir.resolve(savedFileName(it)) } else null
        val snapshot = Snapshot(path, toJsonc(), preset)
        latest = snapshot
        if (writer.isShutdown) write(snapshot)
        else writer.execute { if (!isReplaced(snapshot)) write(snapshot) }
    }

    /** Waits until every save so far is on disk. */
    fun flush() {
        if (!writer.isShutdown) writer.submit(Runnable {}).get()
    }

    /** Blocks until every queued save is on disk. For when the game closes. */
    @Synchronized
    fun close() = writer.close()

    /** A newer save to another preset does not replace this one. The old preset would miss its last change. */
    private fun isReplaced(snapshot: Snapshot): Boolean {
        val newest = latest ?: return false
        return newest !== snapshot && newest.path == snapshot.path && newest.preset == snapshot.preset
    }

    private fun write(snapshot: Snapshot) {
        try {
            if (saveDenied) saveSettings(snapshot) else retryFileAccess { saveSettings(snapshot) }
            saveDenied = false
        } catch (e: AccessDeniedException) {
            saveDenied = true
            FileAccessWarnings.shared.report(snapshot.path, e)
        } catch (e: IOException) {
            logger.error("Could not save ${snapshot.path}", e)
        }
    }

    private fun saveSettings(snapshot: Snapshot) {
        val path = snapshot.path
        Files.createDirectories(path.parent)
        val temp = path.resolveSibling("${path.fileName}.tmp")
        // On disk before the rename, otherwise a power cut can leave an empty config.jsonc behind
        FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use {
            it.write(ByteBuffer.wrap(snapshot.text.toByteArray(Charsets.UTF_8)))
            it.force(true)
        }
        // The last good file, loaded when config.jsonc can't be read
        if (!skipBackup && !Files.notExists(path) && !preserveIfBroken(path)) {
            Files.copy(path, backup, StandardCopyOption.REPLACE_EXISTING)
        }
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        skipBackup = false
        snapshot.preset?.let { autosave(it, snapshot.text) }
    }

    // Only into a config that is still there, a deleted one isn't made again
    private fun autosave(file: Path, text: String) {
        runCatching {
            try {
                if (autosaveDenied) writeAutosave(file, text) else retryFileAccess { writeAutosave(file, text) }
                autosaveDenied = false
            } catch (e: AccessDeniedException) {
                autosaveDenied = true
                FileAccessWarnings.shared.report(file, e)
            }
        }.onFailure { logger.error("Could not autosave the config", it) }
    }

    private fun writeAutosave(file: Path, text: String) {
        if (!Files.notExists(file)) writePreset(file, text)
    }

    private val savedDir: Path get() = path.resolveSibling("configs")

    /** Writes the settings like config.jsonc to configs/<name>.jsonc next to it, the file of that name is replaced. */
    fun saveAs(name: String) {
        flush()
        retryFileAccess {
            Files.createDirectories(savedDir)
            writePreset(savedDir.resolve(savedFileName(name)), toJsonc())
        }
    }

    private fun writePreset(file: Path, text: String) {
        if (!Files.notExists(file)) preserveIfBroken(file)
        val temp = file.resolveSibling("${file.fileName}.tmp")
        Files.writeString(temp, text)
        Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    /** The names of the configs [saveAs] wrote, A to Z. */
    fun savedConfigs(): List<String> {
        if (!Files.isDirectory(savedDir)) return emptyList()
        val files = Files.list(savedDir).use { it.toList() }
        return files.asSequence().map { it.fileName.toString() }.filter { it.endsWith(SAVED_EXTENSION) }
            .map { savedName(it.removeSuffix(SAVED_EXTENSION)) }.sortedBy { it.lowercase() }.toList()
    }

    /** Whether a config is saved as [name]. */
    fun hasSaved(name: String): Boolean = Files.exists(savedDir.resolve(savedFileName(name)))

    /** Saves the current settings as [name] when nothing is saved under that name yet. */
    fun ensureSaved(name: String) {
        if (!hasSaved(name)) saveAs(name)
    }

    /** Brings settings JSON of an older [version] up to date. Configs with old file layouts override this. */
    protected open fun upgrade(json: JsonObject) {}

    /** What [loadSaved] with [name] would change, in the order of the settings screen. Fails like [loadSaved]. */
    fun diffWithSaved(name: String): List<SettingChange> {
        flush()
        val json = checkNotNull(read(savedDir.resolve(savedFileName(name)))) { "the file is missing or broken" }
        upgrade(json)
        return diff(json)
    }

    fun deleteSaved(name: String) {
        flush()
        Files.deleteIfExists(savedDir.resolve(savedFileName(name)))
    }

    /** Fails when a config named [to] is already there. */
    fun renameSaved(from: String, to: String) {
        flush()
        Files.move(savedDir.resolve(savedFileName(from)), savedDir.resolve(savedFileName(to)))
    }

    /** Saves the settings of a code from [exportCode] as [name], fails when that name is taken. */
    fun importAs(name: String, code: String) {
        val decoded = requireNotNull(ConfigCode.decodeDetailed(code, allCodeSchemas())) { "this is not an SBO settings code" }
        val json = withParts(decoded.json, decoded.resetMissing)
        Files.createDirectories(savedDir)
        Files.writeString(savedDir.resolve(savedFileName(name)), json.toString(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    }

    /** Decodes a code from [exportCode] using the schemas of this config, null for any other text. */
    fun decodeCode(code: String): JsonObject? = ConfigCode.decode(code, allCodeSchemas())

    private fun allCodeSchemas(): Map<Int, CodeSchema> =
        if (codeSchemas.isEmpty()) registeredSchemas else registeredSchemas + codeSchemas

    /**
     * These settings as a short code to share. Only values that differ from defaults are written. Without [parts] it
     * covers every piece. With [parts] importing changes only those pieces.
     */
    fun exportCode(parts: Collection<SettingsPart>? = null): String = ConfigCode.encode(this, parts)

    /** The current settings with the pieces of [code] put in. When [resetMissing] is true, omitted entries reset to default. */
    private fun withParts(code: JsonObject, resetMissing: Boolean): JsonObject {
        upgrade(code)
        val base = values().apply { addProperty(VERSION_KEY, version) }
        for (part in partsOf(code)) {
            val source = code.objectAt(part.path, create = false) ?: if (resetMissing) JsonObject() else continue
            val target = checkNotNull(base.objectAt(part.path, create = true))
            part.category.entries.filter(part::owns).forEach { entry ->
                val value = source.get(entry.id)
                if (value != null) target.add(entry.id, value) else if (resetMissing) target.remove(entry.id)
            }
            val sub = part.sub ?: continue
            val disabled = target.disabledSubs().apply { if (sub.title in source.disabledSubs()) add(sub.title) else remove(sub.title) }
            target.add(DISABLED_SUBS_KEY, JsonArray().apply { disabled.forEach(::add) })
        }
        return base
    }

    private fun partsOf(code: JsonObject): List<SettingsPart> {
        val keys = (code.get(PARTS_KEY) as? JsonArray ?: return parts()).mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString }
        val known = parts().associateBy { it.key }
        return keys.mapNotNull(known::get)
    }

    /** How the settings screen names [part]. */
    fun partName(part: SettingsPart): String {
        val category = if (part.category === this) "General" else part.category.name
        return part.sub?.let { "$category: ${it.title}" } ?: category
    }

    /** Sets the new value of every change and saves. Changes into the preset in use. */
    fun apply(changes: Collection<SettingChange>) {
        changes.forEach { change -> (change.element as? Sub)?.setEnabled(change.to == true) }
        changes.forEach { change ->
            @Suppress("UNCHECKED_CAST")
            (change.element as? ConfigEntry<Any?>)?.set(change.to)
        }
        save()
    }

    /** Replaces every setting with the config saved as [name] and saves that as the current one. */
    fun loadSaved(name: String) {
        flush()
        val json = checkNotNull(read(savedDir.resolve(savedFileName(name)))) { "the file is missing or broken" }
        resetAll()
        load(json)
        // The config that was in use keeps its own settings
        save(autosave = false)
    }

    fun toJsonc(): String = StringBuilder().also {
        write(it, 0, listOf(VERSION_KEY to (VERSION_COMMENT to JsonPrimitive(version))))
    }.toString()

    companion object {
        const val VERSION_KEY = "rconfig:version"
        private const val VERSION_COMMENT = "The version of the config file. Do not change this unless you know what you are doing."

        fun parse(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

        private const val PARTS_KEY = "sbo:parts"
        private val registeredSchemas = ConcurrentHashMap<Int, CodeSchema>()

        /** Registers [schemas] so static [decodeCode] can decode codes written with them. */
        fun registerCodeSchemas(schemas: Map<Int, CodeSchema>) {
            registeredSchemas.putAll(schemas)
        }

        /** The settings of a code from [exportCode], null for any other text. Missing settings are the defaults. */
        fun decodeCode(code: String): JsonObject? = ConfigCode.decode(code, registeredSchemas)

        private const val SAVED_EXTENSION = ".jsonc"
        private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
        private val ESCAPED = Regex("%([0-9a-f]{2})")

        private fun escape(c: Char) = "%" + c.code.toString(16).padStart(2, '0')

        // Any name works: what Windows doesn't allow in a file name is written as %xx, and % itself so it reads back
        internal fun savedFileName(name: String): String {
            val out = StringBuilder()
            name.forEachIndexed { i, c ->
                val trailing = i == name.lastIndex && (c == '.' || c == ' ')
                out.append(if (c in "<>:\"/\\|?*%" || c.code < 32 || trailing) escape(c) else c.toString())
            }
            var file = out.toString()
            if (file.substringBefore('.').uppercase() in RESERVED) file = escape(file[0]) + file.drop(1)
            return file + SAVED_EXTENSION
        }

        internal fun savedName(file: String) = ESCAPED.replace(file) { it.groupValues[1].toInt(16).toChar().toString() }
    }
}

private const val INDENT = "    "

internal fun ConfigEntry<*>.load(json: JsonElement): Boolean {
    @Suppress("UNCHECKED_CAST")
    val entry = this as ConfigEntry<Any?>
    val value = entry.parse(json) ?: return false
    entry.set(value)
    return true
}

private fun JsonElement.toString(indentation: Int): String {
    if (!isJsonArray) return toString()
    val array = asJsonArray
    if (array.isEmpty) return "[]"
    return array.joinToString(",\n", "[\n", "\n" + INDENT.repeat(indentation) + "]") {
        INDENT.repeat(indentation + 1) + it.toString(indentation + 1)
    }
}

private fun writeObject(out: StringBuilder, indentation: Int, members: List<Triple<String, List<String>, String>>) {
    if (members.isEmpty()) {
        out.append("{}")
        return
    }
    val pad = INDENT.repeat(indentation + 1)
    out.append("{\n")
    members.forEachIndexed { i, (key, comments, value) ->
        val lines = comments.flatMap { it.lines() }
        if (lines.size == 1) {
            out.append(pad).append("// ").append(lines[0]).append('\n')
        } else if (lines.size > 1) {
            out.append(pad).append("/*\n")
            lines.forEach { out.append(pad).append(" * ").append(it).append('\n') }
            out.append(pad).append(" */\n")
        }
        out.append(pad).append('"').append(key).append("\": ").append(value)
        out.append(if (i < members.lastIndex) ",\n" else "\n")
    }
    out.append(INDENT.repeat(indentation)).append('}')
}
