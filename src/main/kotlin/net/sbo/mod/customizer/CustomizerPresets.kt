package net.sbo.mod.customizer

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import net.sbo.mod.utils.data.SboFolder
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.math.abs
import kotlin.math.round

@Serializable
internal data class CustomizerPreset(
    val name: String,
    @Serializable(with = PresetSettingsSerializer::class)
    val settings: CustomizerSettings? = null,
)

private object PresetSettingsSerializer : KSerializer<CustomizerSettings?> {
    override val descriptor: SerialDescriptor = CustomizerSettings.serializer().descriptor.nullable

    override fun deserialize(decoder: Decoder): CustomizerSettings? {
        val json = (decoder as? JsonDecoder)?.json ?: error("Preset settings require JSON.")
        val value = decoder.decodeSerializableValue(kotlinx.serialization.json.JsonElement.serializer())
        if (value is JsonObject && value.isEmpty()) return null
        return json.decodeFromJsonElement(CustomizerSettings.serializer(), value)
    }

    override fun serialize(encoder: Encoder, value: CustomizerSettings?) {
        val json = (encoder as? JsonEncoder)?.json ?: error("Preset settings require JSON.")
        encoder.encodeSerializableValue(
            kotlinx.serialization.json.JsonElement.serializer(),
            value?.let { json.encodeToJsonElement(CustomizerSettings.serializer(), it) } ?: JsonObject(emptyMap()),
        )
    }
}

/** Slot numbers in the file and in the editor are both 1-based. Unused slots have no settings yet. */
@Serializable
internal data class CustomizerPresets(val selectedPreset: Int, val presets: List<CustomizerPreset>) {
    init {
        require(presets.size == COUNT && selectedPreset in 1..COUNT) {
            "Invalid preset slots or selection."
        }
        require(presets.all { validName(it.name) }) { "Invalid preset name." }
    }

    val active: CustomizerPreset get() = presets[selectedPreset - 1]

    fun select(number: Int, preset: CustomizerPreset = presets[number - 1]) = CustomizerPresets(
        number, presets.mapIndexed { index, old -> if (index == number - 1) preset else old }
    )

    fun edit(settings: CustomizerSettings) = select(selectedPreset, active.copy(settings = settings))

    fun withActiveSettings(settings: CustomizerSettings, account: OwnCustomizerResponse): CustomizerPresets =
        select(selectedPreset, active.copy(settings = settings.takeUnless { it == plain(account) }))

    fun effectiveSettings(number: Int, account: OwnCustomizerResponse): CustomizerSettings =
        presets[number - 1].settings ?: plain(account)

    fun write(file: Path) {
        val tmp = Files.createTempFile(file.parent, ".sbocustomizer-", ".tmp")
        try {
            Files.writeString(tmp, json.encodeToString(this))
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        val file: Path get() = SboFolder.shared.resolve(SboFolder.CUSTOMIZER_PRESETS)
        const val COUNT = 5
        const val NAME_LIMIT = 32
        private val json = Json { prettyPrint = true }

        fun validName(name: String) = name.isNotBlank() && name.length <= NAME_LIMIT && name.none { it.isISOControl() }

        fun load(file: Path, live: CustomizerSettings): CustomizerPresets {
            if (!Files.notExists(file)) {
                val data = json.parseToJsonElement(Files.readString(file)).jsonObject
                if ("presets" in data) return json.decodeFromJsonElement(serializer(), data)
                // Only migrate a recognizable single look. Preserve it exactly, even if it differs from the server.
                json.decodeFromJsonElement(CustomizerSettings.serializer(), data)
                val backup = file.resolveSibling("${file.fileName}.before-presets")
                if (Files.notExists(backup)) Files.copy(file, backup)
                else check(Files.mismatch(file, backup) == -1L) { "A different migration backup already exists." }
            }
            val slots = (1..COUNT).map { CustomizerPreset("Preset $it", if (it == 1) live else null) }
            return CustomizerPresets(1, slots).also { it.write(file) }
        }

        fun plain(account: OwnCustomizerResponse) = CustomizerSettings(
            enabled = true, stat = "none", color = account.rankInfo?.color ?: "#FFFFFF",
        ).withTeamTagPlaces(if (account.team) TeamTagPlace.ALL else emptySet())
    }
}

@Serializable
private data class SharedPreset(val format: String, val version: Int, val settings: CustomizerSettings)

internal object PresetClipboard {
    private const val FORMAT = "sbo-customizer"
    private val hex = Regex("#[0-9a-fA-F]{6}")

    fun encode(settings: CustomizerSettings): String = Json.encodeToString(SharedPreset(FORMAT, 1, settings))

    // The settings decoder accepts some quoted numbers/booleans and repeated properties.
    // Check the actual JSON tokens against the export schema before decoding their values.
    private fun JsonReader.checkField(field: SerialDescriptor) {
        val token = peek()
        if (token == JsonToken.NULL && field.isNullable) return nextNull()
        when (field.kind) {
            StructureKind.CLASS -> {
                require(token == JsonToken.BEGIN_OBJECT) { "Expected an object at $path." }
                beginObject()
                val seen = mutableSetOf<String>()
                while (hasNext()) {
                    val key = nextName()
                    val index = field.getElementIndex(key)
                    require(index >= 0 && seen.add(key)) { "Unknown or repeated preset field at $path." }
                    checkField(field.getElementDescriptor(index))
                }
                endObject()
            }
            StructureKind.LIST -> {
                require(token == JsonToken.BEGIN_ARRAY) { "Expected a list at $path." }
                beginArray()
                while (hasNext()) checkField(field.getElementDescriptor(0))
                endArray()
            }
            else -> {
                val expected = when (field.kind) {
                    PrimitiveKind.STRING -> JsonToken.STRING
                    PrimitiveKind.BOOLEAN -> JsonToken.BOOLEAN
                    PrimitiveKind.INT, PrimitiveKind.FLOAT -> JsonToken.NUMBER
                    else -> error("Unsupported preset field type.")
                }
                require(token == expected) { "Wrong value type at $path." }
                skipValue()
            }
        }
    }

    fun decode(text: String, account: OwnCustomizerResponse): CustomizerSettings {
        require(text.length <= 32_768) { "The clipboard preset is too large." }
        val shared = try {
            JsonReader(text.reader()).use {
                it.strictness = Strictness.STRICT
                it.checkField(SharedPreset.serializer().descriptor)
                require(it.peek() == JsonToken.END_DOCUMENT) { "Unexpected data after the preset." }
            }
            Json.decodeFromString<SharedPreset>(text)
        } catch (_: IOException) {
            throw IllegalArgumentException("The clipboard does not contain valid JSON.")
        } catch (_: SerializationException) {
            throw IllegalArgumentException("The clipboard does not contain a valid SBO Customizer preset.")
        }
        require(shared.format == FORMAT && shared.version == 1) { "Unsupported preset format or version." }
        val settings = shared.settings
        require(settings.stat == "none" || account.stats.any { it.id == settings.stat }) { "This stat is unavailable." }
        val places = settings.places
        val lists = listOf(places?.logo, places?.level, places?.name, places?.rank, settings.teamTagIn)
        require(lists.filterNotNull().all { it.size == it.distinct().size && TeamTagPlace.ALL.containsAll(it) } &&
            places?.stat.orEmpty().all { it == TeamTagPlace.HEAD } && places?.stat.orEmpty().size <= 1) {
            "Invalid display locations."
        }
        require(account.team || settings.teamTagPlaces.isEmpty() || settings.teamTagPlaces == account.settings?.teamTagPlaces) {
            "This preset uses team tag locations unavailable to your account."
        }
        val colors = settings.colors
        for (part in listOf(CustomizerPart.STAT, CustomizerPart.NAME, CustomizerPart.LEVEL, CustomizerPart.RANK, CustomizerPart.TAG)) {
            val color = colors?.get(part) ?: continue
            require(part in CustomizerPart.BRACKETS || color.open == null && color.close == null) { "Invalid bracket colors for $part." }
            require(part == CustomizerPart.RANK || color.plus == null) { "Only the rank has a plus color." }
            require(part in CustomizerPart.CHAINS || color.chain != true) { "Invalid chained effect for $part." }
        }
        val parts = listOfNotNull(PartColor(settings.color, settings.colorTo), colors?.stat, colors?.name,
            colors?.level, colors?.rank, colors?.tag)
        fun symbols(before: String?, after: String?) {
            require(listOfNotNull(before, after).all { it in account.symbols }) { "This symbol is unavailable." }
        }
        for (part in parts) {
            require((part.stops + listOfNotNull(part.open, part.close, part.plus)).all(hex::matches)) { "Invalid hex color." }
            require(part.mid.isNullOrEmpty() || part.to != null) { "A gradient needs an end color." }
            require(part.to == null || account.gradient && part.stops.size <= account.gradientColors) {
                "This gradient is unavailable for your rank."
            }
            require(part.effect == null || part.effect in CustomizerEffect.ALL) { "Unknown color effect." }
            require(part.motion == null || part.motion in CustomizerMotion.ALL) { "Unknown letter motion." }
            symbols(part.before, part.after)
        }
        symbols(settings.look?.before, settings.look?.after)
        settings.look?.size?.let { size ->
            val sizes = account.sizes
            require(size == 1f || sizes != null && size in sizes.min..sizes.max &&
                abs(size / sizes.step - round(size / sizes.step)) < 0.001f) { "This player size is unavailable." }
        }
        return settings
    }
}
