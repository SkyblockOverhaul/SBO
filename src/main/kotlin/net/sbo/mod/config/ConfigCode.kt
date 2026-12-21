package net.sbo.mod.config

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/**
 * A frozen table of part keys, entry locations and common value tokens for compact settings codes.
 *
 * Once a schema [id] ships, its [parts], [entries] and [dictionary] must never change or reorder.
 * New settings work automatically through the string fallback, or can use a new schema id.
 *
 * @property id unique schema id in 1..127 stored in the code header
 * @property parts ordered part keys matching [SettingsPart.key]
 * @property entries ordered pairs of category path and entry id
 * @property dictionary raw UTF-8 bytes loaded as the deflate preset dictionary
 */
class CodeSchema(
    val id: Int,
    val parts: List<String>,
    val entries: List<Pair<List<String>, String>>,
    val dictionary: ByteArray = ByteArray(0),
) {
    init {
        require(id in 1..MAX_SCHEMA_ID) { "Schema id must be in 1..$MAX_SCHEMA_ID" }
    }

    internal val partIndex: Map<String, Int> = parts.withIndex().associate { (i, key) -> key to i }
    internal val entryIndex: Map<Pair<List<String>, String>, Int> = entries.withIndex().associate { (i, entry) -> entry to i }

    companion object {
        private const val MAX_SCHEMA_ID = 127

        /** Builds a schema from a flat map of category path to entry ids and a plain text dictionary. */
        fun of(
            id: Int,
            parts: List<String>,
            entries: Map<String, List<String>>,
            dictionary: String = "",
        ): CodeSchema {
            val flattened = buildList {
                for ((pathKey, ids) in entries) {
                    val path = if (pathKey.isEmpty()) emptyList() else pathKey.split('/')
                    for (entryId in ids) add(path to entryId)
                }
            }
            return CodeSchema(id, parts, flattened, dictionary.toByteArray(Charsets.UTF_8))
        }
    }
}

/**
 * A decoded settings code payload.
 *
 * @property json decoded settings tree including version and optional parts list
 * @property resetMissing whether entries missing inside included parts reset to defaults on import
 */
internal data class DecodedCode(val json: JsonObject, val resetMissing: Boolean)

/**
 * Encodes and decodes shareable settings codes.
 *
 * New codes use the compact binary `SBO2:` format with standard Base64 text, omitting defaults for both full and
 * partial shares. Decoding also accepts legacy `SBO1:` codes.
 */
internal object ConfigCode {
    private const val V1_PREFIX = "SBO1:"
    private const val V2_PREFIX = "SBO2:"
    private const val PARTS_KEY = "sbo:parts"
    private const val MAX_CODE = 1_000_000

    private const val FLAG_PARTS = 1 shl 0
    private const val FLAG_DISABLED_SUBS = 1 shl 1
    private const val FLAG_INDEXED = 1 shl 2
    private const val FLAG_EXTRA = 1 shl 3
    private const val FLAG_KNOWN_MASK = FLAG_PARTS or FLAG_DISABLED_SUBS or FLAG_INDEXED or FLAG_EXTRA

    private const val TAG_FALSE = 0
    private const val TAG_TRUE = 1
    private const val TAG_INT = 2
    private const val TAG_LONG = 3
    private const val TAG_FLOAT = 4
    private const val TAG_DOUBLE = 5
    private const val TAG_STRING = 6
    private const val TAG_STRINGS = 7

    /** Encodes [config] as an `SBO2:` code. Without [parts] it covers every part, otherwise only [parts]. */
    fun encode(config: Config, parts: Collection<SettingsPart>?): String {
        val schema = config.codeSchema
        val uniqueParts = parts?.distinctBy { it.key }
        val disabledSubs = collectDisabledSubs(config, uniqueParts)
        val indexed = mutableListOf<Pair<Int, ConfigEntry<*>>>()
        val extraByPath = LinkedHashMap<String, MutableList<ConfigEntry<*>>>()

        for ((path, entry) in collectChangedEntries(config, uniqueParts)) {
            val idx = if (schema != null) schema.entryIndex[path to entry.id] else null
            if (idx != null) indexed += idx to entry
            else extraByPath.getOrPut(path.joinToString("/")) { mutableListOf() } += entry
        }
        indexed.sortBy { it.first }

        val flags = (if (uniqueParts != null) FLAG_PARTS else 0) or
            (if (disabledSubs.isNotEmpty()) FLAG_DISABLED_SUBS else 0) or
            (if (indexed.isNotEmpty()) FLAG_INDEXED else 0) or
            if (extraByPath.isNotEmpty()) FLAG_EXTRA else 0

        val payload = ByteArrayOutputStream()
        DataOutputStream(payload).use { out ->
            out.writeIndex(config.version)
            out.writeByte(flags)
            if (uniqueParts != null) writeParts(out, uniqueParts, schema)
            if (disabledSubs.isNotEmpty()) writeDisabledSubs(out, disabledSubs, schema)
            if (indexed.isNotEmpty()) writeIndexed(out, indexed)
            if (extraByPath.isNotEmpty()) writeExtra(out, extraByPath)
        }

        val raw = payload.toByteArray()
        val deflated = deflateRaw(raw, schema?.dictionary ?: ByteArray(0))
        val compressed = deflated.size < raw.size
        val body = if (compressed) deflated else raw
        val schemaId = schema?.id ?: 0
        val compressedFlag = if (compressed) 1 else 0
        val frame = ByteArray(body.size + 1)
        frame[0] = (schemaId shl 1 or compressedFlag).toByte()
        System.arraycopy(body, 0, frame, 1, body.size)
        return V2_PREFIX + Base64.getEncoder().withoutPadding().encodeToString(frame)
    }

    /** Decodes an `SBO2:` or legacy `SBO1:` code into a JSON object, or null when invalid. */
    fun decode(code: String, schemas: Map<Int, CodeSchema>): JsonObject? = decodeDetailed(code, schemas)?.json

    /** Decodes an `SBO2:` or legacy `SBO1:` code along with whether omitted entries reset to default. */
    fun decodeDetailed(code: String, schemas: Map<Int, CodeSchema>): DecodedCode? = runCatching {
        val text = code.trim()
        when {
            text.startsWith(V2_PREFIX) -> DecodedCode(decodeV2(text.removePrefix(V2_PREFIX), schemas), resetMissing = true)
            text.startsWith(V1_PREFIX) -> decodeV1(text.removePrefix(V1_PREFIX))?.let { DecodedCode(it, resetMissing = !it.has(PARTS_KEY)) }
            else -> null
        }
    }.getOrNull()

    private fun decodeV1(body: String): JsonObject? {
        require(body.length + V1_PREFIX.length <= MAX_CODE)
        val packed = Base64.getUrlDecoder().decode(body)
        val bytes = InflaterInputStream(packed.inputStream()).use { it.readNBytes(MAX_CODE + 1) }
        require(bytes.size <= MAX_CODE)
        return Config.parse(String(bytes, Charsets.UTF_8)).takeIf { it.has(Config.VERSION_KEY) }
    }

    private fun decodeV2(body: String, schemas: Map<Int, CodeSchema>): JsonObject {
        require(body.isNotEmpty() && body.length + V2_PREFIX.length <= MAX_CODE)
        val frame = Base64.getDecoder().decode(body)
        require(frame.size >= 3)
        val header = frame[0].toInt() and 0xFF
        val compressed = header and 1 != 0
        val schemaId = header ushr 1
        val schema = if (schemaId == 0) null else requireNotNull(schemas[schemaId])
        val bodyBytes = frame.copyOfRange(1, frame.size)
        val payload = if (compressed) inflateRaw(bodyBytes, schema?.dictionary ?: ByteArray(0)) else bodyBytes

        return DataInputStream(payload.inputStream()).use { input ->
            val version = input.readIndex()
            val flags = input.readUnsignedByte()
            require(flags and FLAG_KNOWN_MASK.inv() == 0)
            val out = JsonObject().apply { addProperty(Config.VERSION_KEY, version) }
            if (flags and FLAG_PARTS != 0) readParts(input, schema, out)
            if (flags and FLAG_DISABLED_SUBS != 0) readDisabledSubs(input, schema, out)
            if (flags and FLAG_INDEXED != 0) readIndexed(input, requireNotNull(schema), out)
            if (flags and FLAG_EXTRA != 0) readExtra(input, out)
            require(input.read() == -1)
            out
        }
    }

    private fun collectDisabledSubs(config: Config, parts: List<SettingsPart>?): List<String> {
        if (parts != null) return parts.mapNotNull { part -> part.sub?.takeIf { !it.enabled }?.let { part.key } }
        val out = mutableListOf<String>()
        fun walk(category: Category, path: List<String>) {
            val prefix = path.joinToString("/")
            category.subs.filterNot { it.enabled }.forEach { out += "$prefix|${it.title}" }
            category.categories.forEach { (id, child) -> walk(child, path + id) }
        }
        walk(config, emptyList())
        return out
    }

    private fun collectChangedEntries(config: Config, parts: List<SettingsPart>?): List<Pair<List<String>, ConfigEntry<*>>> {
        if (parts != null) {
            return buildList {
                for (part in parts) {
                    part.category.entries.filter { part.owns(it) && !it.isDefault() }.forEach { add(part.path to it) }
                }
            }
        }
        val out = mutableListOf<Pair<List<String>, ConfigEntry<*>>>()
        fun walk(category: Category, path: List<String>) {
            category.entries.filterNot { it.isDefault() }.forEach { out += path to it }
            category.categories.forEach { (id, child) -> walk(child, path + id) }
        }
        walk(config, emptyList())
        return out
    }

    private fun writeParts(out: DataOutputStream, parts: List<SettingsPart>, schema: CodeSchema?) {
        if (schema == null) {
            out.writeIndex(parts.size)
            parts.forEach { out.writeUTF(it.key) }
            return
        }
        val mask = ByteArray((schema.parts.size + 7) / 8)
        val extra = mutableListOf<String>()
        var highest = -1
        for (part in parts) {
            val idx = schema.partIndex[part.key]
            if (idx != null) {
                val byteIdx = idx ushr 3
                mask[byteIdx] = (mask[byteIdx].toInt() or (1 shl (idx and 7))).toByte()
                if (byteIdx > highest) highest = byteIdx
            } else extra += part.key
        }
        out.writeByte(highest + 1)
        if (highest >= 0) out.write(mask, 0, highest + 1)
        out.writeIndex(extra.size)
        extra.forEach(out::writeUTF)
    }

    private fun readParts(input: DataInputStream, schema: CodeSchema?, out: JsonObject) {
        val array = JsonArray()
        if (schema == null) {
            repeat(input.readIndex()) { array.add(input.readUTF()) }
        } else {
            val maskLen = input.readUnsignedByte()
            require(maskLen <= (schema.parts.size + 7) / 8)
            for (byteIdx in 0 until maskLen) {
                val bits = input.readUnsignedByte()
                for (bit in 0 until 8) {
                    if (bits and (1 shl bit) != 0) {
                        val idx = (byteIdx shl 3) + bit
                        require(idx < schema.parts.size)
                        array.add(schema.parts[idx])
                    }
                }
            }
            repeat(input.readIndex()) { array.add(input.readUTF()) }
        }
        out.add(PARTS_KEY, array)
    }

    private fun writeDisabledSubs(out: DataOutputStream, disabled: List<String>, schema: CodeSchema?) {
        if (schema == null) {
            out.writeIndex(disabled.size)
            disabled.forEach(out::writeUTF)
            return
        }
        val known = mutableListOf<Int>()
        val extra = mutableListOf<String>()
        for (key in disabled) {
            val idx = schema.partIndex[key]
            if (idx != null) known += idx else extra += key
        }
        known.sort()
        out.writeIndex(known.size)
        var prev = 0
        for (idx in known) {
            out.writeIndex(idx - prev)
            prev = idx + 1
        }
        out.writeIndex(extra.size)
        extra.forEach(out::writeUTF)
    }

    private fun readDisabledSubs(input: DataInputStream, schema: CodeSchema?, out: JsonObject) {
        if (schema == null) {
            repeat(input.readIndex()) { addDisabledSub(out, input.readUTF()) }
            return
        }
        val knownCount = input.readIndex()
        require(knownCount <= schema.parts.size)
        var prev = 0
        repeat(knownCount) {
            val idx = prev + input.readIndex()
            require(idx in schema.parts.indices)
            prev = idx + 1
            addDisabledSub(out, schema.parts[idx])
        }
        repeat(input.readIndex()) { addDisabledSub(out, input.readUTF()) }
    }

    private fun addDisabledSub(out: JsonObject, key: String) {
        val sep = key.indexOf('|')
        require(sep >= 0 && sep + 1 < key.length)
        val pathStr = key.substring(0, sep)
        val title = key.substring(sep + 1)
        val path = if (pathStr.isEmpty()) emptyList() else pathStr.split('/')
        val target = checkNotNull(out.objectAt(path, create = true))
        val array = target.get(Category.DISABLED_SUBS_KEY) as? JsonArray
            ?: JsonArray().also { target.add(Category.DISABLED_SUBS_KEY, it) }
        val primitive = JsonPrimitive(title)
        if (primitive !in array) array.add(primitive)
    }

    private fun writeIndexed(out: DataOutputStream, entries: List<Pair<Int, ConfigEntry<*>>>) {
        out.writeIndex(entries.size)
        var prev = 0
        for ((idx, entry) in entries) {
            out.writeIndex(idx - prev)
            prev = idx + 1
            writeValue(out, entry)
        }
    }

    private fun readIndexed(input: DataInputStream, schema: CodeSchema, out: JsonObject) {
        val count = input.readIndex()
        require(count <= schema.entries.size)
        var prev = 0
        repeat(count) {
            val idx = prev + input.readIndex()
            require(idx in schema.entries.indices)
            prev = idx + 1
            val (path, entryId) = schema.entries[idx]
            checkNotNull(out.objectAt(path, create = true)).add(entryId, readValue(input))
        }
    }

    private fun writeExtra(out: DataOutputStream, extra: Map<String, List<ConfigEntry<*>>>) {
        out.writeIndex(extra.size)
        for ((pathKey, entries) in extra) {
            out.writeUTF(pathKey)
            out.writeIndex(entries.size)
            for (entry in entries) {
                out.writeUTF(entry.id)
                writeValue(out, entry)
            }
        }
    }

    private fun readExtra(input: DataInputStream, out: JsonObject) {
        repeat(input.readIndex()) {
            val pathKey = input.readUTF()
            val path = if (pathKey.isEmpty()) emptyList() else pathKey.split('/')
            val target = checkNotNull(out.objectAt(path, create = true))
            repeat(input.readIndex()) { target.add(input.readUTF(), readValue(input)) }
        }
    }

    private fun writeValue(out: DataOutputStream, entry: ConfigEntry<*>) {
        when (entry) {
            is BooleanEntry -> out.writeByte(if (entry.value) TAG_TRUE else TAG_FALSE)
            is ColorEntry -> {
                out.writeByte(TAG_INT)
                out.writeInt(entry.value)
            }
            is NumberEntry<*> -> writeNumber(out, entry.value)
            is StringEntry -> writeTaggedString(out, entry.value)
            is ChoiceEntry -> writeTaggedString(out, entry.value)
            is KeybindEntry -> writeTaggedString(out, entry.value)
            is OptionEntry<*> -> writeTaggedString(out, entry.toJson().asString)
            is StringsEntry -> writeTaggedStrings(out, entry.value.asList())
            is OptionsEntry<*> -> {
                val array = entry.toJson()
                writeTaggedStrings(out, List(array.size()) { array[it].asString })
            }
        }
    }

    private fun writeNumber(out: DataOutputStream, value: Number) {
        when (value) {
            is Int -> {
                out.writeByte(TAG_INT)
                out.writeInt(value)
            }
            is Long -> {
                out.writeByte(TAG_LONG)
                out.writeLong(value)
            }
            is Float -> {
                out.writeByte(TAG_FLOAT)
                out.writeFloat(value)
            }
            is Double -> {
                val asFloat = value.toFloat()
                if (value.isFinite() && asFloat.toDouble() == value) {
                    out.writeByte(TAG_FLOAT)
                    out.writeFloat(asFloat)
                } else {
                    out.writeByte(TAG_DOUBLE)
                    out.writeDouble(value)
                }
            }
            else -> {
                out.writeByte(TAG_DOUBLE)
                out.writeDouble(value.toDouble())
            }
        }
    }

    private fun writeTaggedString(out: DataOutputStream, value: String) {
        out.writeByte(TAG_STRING)
        out.writeUTF(value)
    }

    private fun writeTaggedStrings(out: DataOutputStream, values: List<String>) {
        out.writeByte(TAG_STRINGS)
        out.writeIndex(values.size)
        values.forEach(out::writeUTF)
    }

    private fun readValue(input: DataInputStream): JsonElement = when (input.readUnsignedByte()) {
        TAG_FALSE -> JsonPrimitive(false)
        TAG_TRUE -> JsonPrimitive(true)
        TAG_INT -> JsonPrimitive(input.readInt())
        TAG_LONG -> JsonPrimitive(input.readLong())
        TAG_FLOAT -> JsonPrimitive(input.readFloat())
        TAG_DOUBLE -> JsonPrimitive(input.readDouble())
        TAG_STRING -> JsonPrimitive(input.readUTF())
        TAG_STRINGS -> JsonArray().apply { repeat(input.readIndex()) { add(input.readUTF()) } }
        else -> throw IllegalArgumentException("Unknown value tag")
    }

    private fun DataOutputStream.writeIndex(value: Int) {
        if (value < 255) writeByte(value) else {
            writeByte(255)
            writeShort(value)
        }
    }

    private fun DataInputStream.readIndex(): Int {
        val first = readUnsignedByte()
        return if (first < 255) first else readUnsignedShort()
    }

    private fun deflateRaw(input: ByteArray, dictionary: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            if (dictionary.isNotEmpty()) deflater.setDictionary(dictionary)
            val out = ByteArrayOutputStream()
            DeflaterOutputStream(out, deflater).use { it.write(input) }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflateRaw(input: ByteArray, dictionary: ByteArray): ByteArray {
        val inflater = Inflater(true)
        try {
            if (dictionary.isNotEmpty()) inflater.setDictionary(dictionary)
            val source = input.inputStream()
            val bytes = InflaterInputStream(source, inflater).use { it.readNBytes(MAX_CODE + 1) }
            require(bytes.size <= MAX_CODE && inflater.finished() && inflater.remaining == 0 && source.available() == 0)
            return bytes
        } finally {
            inflater.end()
        }
    }
}
