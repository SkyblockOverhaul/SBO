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
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import kotlin.reflect.KProperty0

open class Category(val id: String) : EntriesBuilder() {

    open val name: String get() = id
    open val description: String get() = ""

    /** The heading the category sits under in the settings sidebar, like Diana. Empty for none. */
    open val section: String get() = ""

    internal val categories = LinkedHashMap<String, Category>()

    fun <T : Category> category(category: T): T {
        require(category.id !in categories) { "Category with id ${category.id} already exists" }
        categories[category.id] = category
        return category
    }

    val entries: List<ConfigEntry<*>> get() = elements.filterIsInstance<ConfigEntry<*>>()
    val children: Collection<Category> get() = categories.values

    // Missing, unknown or invalid values leave the entry as it is
    open fun load(json: JsonObject) {
        // Before the entries, so their change listeners already see the right substate
        (json.get(DISABLED_SUBS_KEY) as? JsonArray)?.let { array ->
            val disabled = array.asSequence().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.asString }
                .toSet()
            subs.forEach { it.setEnabled(it.title !in disabled) }
        }
        for (entry in entries) {
            val data = json.get(entry.id) ?: continue
            if (!entry.load(data)) logger.warn("Invalid value for config entry {}: {}", entry.id, data)
        }
        for ((id, category) in categories) {
            (json.get(id) as? JsonObject)?.let(category::load)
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

    private fun ConfigEntry<*>.isDefault(): Boolean = value.let { if (it is Array<*>) it.contentEquals(default as Array<*>) else it == default }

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

open class Config(val file: String) : Category(file) {

    open val version: Int get() = 0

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

    fun load(configDir: Path) {
        this.configDir = configDir
        linkRequirements()
        existed = Files.exists(path)
        if (existed) {
            val current = read(path)
            val json = current ?: read(backup)
            if (current == null) {
                // Moved away so the save below doesn't copy it over the good backup; kept for a manual rescue
                Files.move(path, path.resolveSibling("${path.fileName}.broken"), StandardCopyOption.REPLACE_EXISTING)
                if (json != null) logger.warn("{} is broken, restored the settings from {}", path, backup.fileName)
                else logger.error("{} is broken and there is no usable backup, using defaults", path)
            }
            json?.let(::load)
        }
        // Not into the saved config: this can be the settings of another account
        save(autosave = false)
    }

    private fun read(file: Path): JsonObject? =
        if (!Files.exists(file)) null
        else runCatching { parse(Files.readString(file)) }.onFailure { logger.error("Could not read {}", file, it) }.getOrNull()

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

    fun save(autosave: Boolean = true) {
        Files.createDirectories(path.parent)
        val temp = path.resolveSibling("${path.fileName}.tmp")
        // On disk before the rename, otherwise a power cut can leave an empty config.jsonc behind
        FileChannel.open(temp, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use {
            it.write(ByteBuffer.wrap(toJsonc().toByteArray(Charsets.UTF_8)))
            it.force(true)
        }
        // The last good file, loaded when config.jsonc can't be read
        if (read(path) != null) Files.copy(path, backup, StandardCopyOption.REPLACE_EXISTING)
        Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        if (autosave) autosave()
    }

    // Only into a config that is still there, a deleted one isn't made again
    private fun autosave() {
        runCatching {
            val name = autosaveTo() ?: return
            val file = savedDir.resolve(savedFileName(name))
            if (Files.exists(file)) Files.writeString(file, toJsonc())
        }.onFailure { logger.error("Could not autosave the config", it) }
    }

    private val savedDir: Path get() = path.resolveSibling("configs")

    /** Writes the settings like config.jsonc to configs/<name>.jsonc next to it, the file of that name is replaced. */
    fun saveAs(name: String) {
        Files.createDirectories(savedDir)
        Files.writeString(savedDir.resolve(savedFileName(name)), toJsonc())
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
        val json = checkNotNull(read(savedDir.resolve(savedFileName(name)))) { "the file is missing or broken" }
        upgrade(json)
        return diff(json)
    }

    fun deleteSaved(name: String) {
        Files.deleteIfExists(savedDir.resolve(savedFileName(name)))
    }

    /** Fails when a config named [to] is already there. */
    fun renameSaved(from: String, to: String) {
        Files.move(savedDir.resolve(savedFileName(from)), savedDir.resolve(savedFileName(to)))
    }

    /** Saves the settings of a code from [exportCode] as [name], fails when that name is taken. */
    fun importAs(name: String, code: String) {
        val json = requireNotNull(decodeCode(code)) { "this is not an SBO settings code" }
        Files.createDirectories(savedDir)
        Files.writeString(savedDir.resolve(savedFileName(name)), json.toString(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    }

    /** These settings as a short code to share: only what differs from the defaults, deflated. */
    fun exportCode(): String {
        val json = changed().apply { addProperty(VERSION_KEY, version) }
        val bytes = ByteArrayOutputStream()
        DeflaterOutputStream(bytes, Deflater(Deflater.BEST_COMPRESSION)).use { it.write(json.toString().toByteArray(Charsets.UTF_8)) }
        return CODE_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray())
    }

    /** Replaces every setting with the config saved as [name] and saves that as the current one. */
    fun loadSaved(name: String) {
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

        private const val CODE_PREFIX = "SBO1:"
        private const val MAX_CODE = 1_000_000

        /** The settings of a code from [exportCode], null for any other text. Missing settings are the defaults. */
        fun decodeCode(code: String): JsonObject? = runCatching {
            val text = code.trim()
            require(text.startsWith(CODE_PREFIX) && text.length <= MAX_CODE)
            val packed = Base64.getUrlDecoder().decode(text.removePrefix(CODE_PREFIX))
            // Capped, a small code can unpack to a huge text
            val bytes = InflaterInputStream(packed.inputStream()).use { it.readNBytes(MAX_CODE + 1) }
            require(bytes.size <= MAX_CODE)
            parse(String(bytes, Charsets.UTF_8)).takeIf { it.has(VERSION_KEY) }
        }.getOrNull()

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
