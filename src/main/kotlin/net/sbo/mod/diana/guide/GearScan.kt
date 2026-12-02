package net.sbo.mod.diana.guide

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.menus.EquipmentReader
import net.sbo.mod.diana.guide.menus.KnownPet
import net.sbo.mod.diana.guide.menus.PetReader
import net.sbo.mod.diana.guide.menus.WornSlot
import net.sbo.mod.profileviewer.DisplayItem
import net.sbo.mod.profileviewer.PlayerItems
import net.sbo.mod.utils.HypixelModApi
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.game.World

/** Whether the player has the item of a guide slot. Unknown when the place it would be in could not be read. */
internal enum class SlotState { HAVE, MISSING, UNKNOWN }

/**
 * A guide slot compared with the items of the player.
 *
 * @property stack the own item of the player. Null when missing or when the profile item is not built yet
 * @property enchants the levels of the guide enchants on the item by enchant id. Null when the item is missing or unknown
 * @property heldItem the Skyblock id of the held item of the found pet
 * @property magicFind the Magic Find the item lore says it gives. Only for slots with [GuideSlot.loreMagicFind]
 * @property note what the closest owned item is missing for the guide like a lower pet rarity
 */
internal class ScannedSlot(
    val slot: GuideSlot,
    val state: SlotState,
    val stack: ItemStack?,
    val enchants: Map<String, Int>?,
    val heldItem: String? = null,
    val magicFind: String? = null,
    val note: String? = null,
    val upgrades: ItemUpgrades? = null
)

/**
 * What else is on an owned item besides the enchants.
 *
 * @property reforge the reforge id in lower case like "ancient". Null without one
 * @property recomb true when the item is recombobulated
 * @property scroll the power ability scroll id like "SAPPHIRE_POWER_SCROLL". Null without one
 * @property name the item name without colors like "Bloodshot Mythos Belt". Some reforge ids differ from the reforge
 * name, the name starts with the reforge name in any case
 */
internal data class ItemUpgrades(val reforge: String?, val recomb: Boolean, val scroll: String?, val name: String = "") {
    /** True when the item carries the reforge [wanted] by its id or by the start of its name. */
    fun hasReforge(wanted: String): Boolean =
        reforge == wanted.lowercase() || name.startsWith("$wanted ", ignoreCase = true)
}

/** Pet rarities from lowest to highest. */
internal val PET_TIERS = listOf("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC")

/**
 * Finds the guide items on the player.
 *
 * Armor hotbar and inventory are read live from the player. Equipment and pets are not sent to the client.
 * They come from the profile items of the SBO backend ([PlayerItems]). Without them those slots are [SlotState.UNKNOWN].
 * Armor and weapons are also looked up in the wardrobe ender chest and backpacks of the profile items.
 * That way a stored item is not shown as missing. Island chests are not in the profile so an item in one counts as missing.
 */
internal object GearScan {
    private const val EQUIPMENT = "Equipment"
    private const val ARMOR = "Armor"
    private val ARMOR_SLOTS = listOf(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)
    private val PROFILE_GROUPS = setOf(EQUIPMENT, "Pets")

    /**
     * A slot only counts what the player carries. Armor counts while worn and the other items while in the inventory.
     * Storage, ender chest, backpacks, wardrobe and equipment sets do not count.
     * Equipment counts while worn. Per slot the newest of equipment menu read, right click and SBO profile decides, see
     * [EquipmentReader.worn].
     * On SkyBlock armor and inventory are only read live. The profile copy of them can be minutes old and would still
     * have an item the player just put away. Off SkyBlock the lobby items mean nothing so the profile copy is used instead.
     */
    fun scan(slots: List<GuideSlot>, profile: PlayerItems?): List<ScannedSlot> {
        val onSkyblock = onSkyblock()
        val player = mc.player?.takeIf { onSkyblock }
        val armorLive = player?.let { p -> ARMOR_SLOTS.map { p.getItemBySlot(it) } }.orEmpty().filter { !it.isEmpty }
        val inventoryLive = player?.let { p -> (0 until 36).map { p.inventory.getItem(it) } }.orEmpty().filter { !it.isEmpty }
        val armorStored = if (onSkyblock) emptyList() else profile?.armor.orEmpty().filterNotNull()
        val inventoryStored = if (onSkyblock) emptyList() else profile?.inventory.orEmpty().filterNotNull()
        val wornStored = profile?.equipment.orEmpty().filterNotNull()
        val pets = petSlots(slots.filter { it.pet != null }, profile)
        return slots.map { slot ->
            pets[slot.key] ?: when (slot.group) {
                ARMOR -> item(slot, armorLive, armorStored, profile)
                EQUIPMENT -> EquipmentReader.worn(slot.ids)?.let { worn(slot, it, profile) } ?: item(slot, emptyList(), wornStored, profile)
                else -> item(slot, inventoryLive, inventoryStored, profile)
            }
        }
    }

    /**
     * Every item slot with its item from anywhere the player has it. Live armor hotbar and inventory come first. Then
     * the worn and stored items of the SBO profile. The Magic Find and Tracking tabs count an item while it is owned.
     * The Loadout keeps [scan] that only counts what is worn or carried. Pet slots are left out.
     */
    fun anywhere(slots: List<GuideSlot>, profile: PlayerItems?): List<ScannedSlot> {
        val live = if (onSkyblock()) liveItems() else emptyList()
        val stored = profile?.let { items -> items.all() + items.stored() }.orEmpty()
        return slots.filter { it.pet == null }.map { slot ->
            val found = item(slot, live, stored, profile)
            if (found.state == SlotState.MISSING && profile == null) ScannedSlot(slot, SlotState.UNKNOWN, null, null) else found
        }
    }

    /**
     * The Skyblock ids of every item the player has, live and from the profile with storage, accessory bag and pets. Null off SkyBlock without a
     * profile, then nothing is known.
     */
    fun ownedIds(profile: PlayerItems?): Set<String>? {
        val onSkyblock = onSkyblock()
        if (!onSkyblock && profile == null) return null
        val live = if (onSkyblock) liveItems().mapNotNull { ItemLookup(it).sbId } else emptyList()
        val stored = profile?.let { items -> items.all() + items.stored() }.orEmpty().mapNotNull(::sbId)
        return (live + stored).toSet()
    }

    /** A slot from a menu read or right click. The icon comes from this session or else from any profile item with that id. */
    private fun worn(slot: GuideSlot, worn: WornSlot, profile: PlayerItems?): ScannedSlot {
        val piece = worn.piece ?: return ScannedSlot(slot, SlotState.MISSING, null, null)
        val stack = worn.stack ?: profile?.let { items -> (items.all() + items.stored()).firstOrNull { sbId(it) == piece.id }?.built?.stack() }
        val upgrades = ItemUpgrades(piece.reforge, piece.recomb, piece.scroll, piece.name)
        return ScannedSlot(slot, SlotState.HAVE, stack, levels(slot, piece.lore, piece.enchants), magicFind = magicFind(slot, piece.lore), upgrades = upgrades)
    }

    private fun item(slot: GuideSlot, live: List<ItemStack>, stored: List<DisplayItem>, profile: PlayerItems?): ScannedSlot {
        live.firstOrNull { ItemLookup(it).sbId in slot.ids }?.let { stack ->
            val lookup = ItemLookup(stack)
            val lore = lookup.cleanLoreList
            return ScannedSlot(slot, SlotState.HAVE, stack, levels(slot, lore, lookup.enchantments), magicFind = magicFind(slot, lore), upgrades = upgrades(lookup))
        }
        stored.firstOrNull { sbId(it) in slot.ids }?.let { item ->
            val lore = item.lore.map { it.removeFormatting() }
            return ScannedSlot(slot, SlotState.HAVE, item.built?.stack(), levels(slot, lore, enchants(item)), magicFind = magicFind(slot, lore), upgrades = upgrades(item))
        }
        val unknown = profile == null && slot.group in PROFILE_GROUPS
        return ScannedSlot(slot, if (unknown) SlotState.UNKNOWN else SlotState.MISSING, null, null)
    }

    /**
     * The pets of the profile with the index of the summoned one. The backend sends the pet menu in [PlayerItems.pets]
     * with the summoned pet first. [PlayerItems.pet] is that same first pet when one is summoned.
     */
    fun pets(profile: PlayerItems?): Pair<List<KnownPet>, Int?> {
        val pets = profile?.pets.orEmpty().mapNotNull { item ->
            val info = petInfo(item) ?: return@mapNotNull null
            KnownPet(
                info.text("type") ?: return@mapNotNull null,
                info.text("tier") ?: "COMMON",
                info.text("heldItem"),
                skinned = info.text("skin")?.isNotEmpty() == true
            )
        }
        return pets to 0.takeIf { profile?.pet != null && pets.isNotEmpty() }
    }

    /**
     * The pet slots filled from the newest pets, see [GuideApi.pets]. Every pet fills one slot only, like two Griffins
     * for dig and for combat. First every slot takes a pet that fully matches. A slot without one gets the closest pet
     * that is still free and a [ScannedSlot.note] with what is wrong, or a note that it needs a second pet when the only
     * one is in use. The icon is the pet item seen in the Pets menu this session or the profile pet item.
     */
    private fun petSlots(slots: List<GuideSlot>, profile: PlayerItems?): Map<String, ScannedSlot> {
        val known = GuideApi.pets
        if (profile == null || known == null) return slots.associate { it.key to ScannedSlot(it, SlotState.UNKNOWN, null, null) }
        val profileItems = profile.pets.mapNotNull { item -> petInfo(item)?.let { info -> item to info } }
        fun icon(pet: KnownPet): ItemStack? = PetReader.stack(pet) ?: profileItems.firstOrNull { (_, info) ->
            info.text("type") == pet.type && info.text("tier") == pet.tier
        }?.first?.built?.stack()
        val all = known.map { OwnedPetItem(it) }
        val used = HashMap<OwnedPetItem, GuideSlot>()
        val result = LinkedHashMap<String, ScannedSlot>()
        slots.forEach { slot ->
            val want = slot.pet ?: return@forEach
            val found = all.firstOrNull { it !in used && it.type == want.type && it.tier == want.tier && it.held?.contains(want.heldItem) == true }
                ?: return@forEach
            used[found] = slot
            result[slot.key] = ScannedSlot(slot, SlotState.HAVE, icon(found.pet), null, found.held)
        }
        slots.filter { it.key !in result }.forEach { slot ->
            val want = slot.pet ?: return@forEach
            val name = title(want.type)
            val free = all.filter { it !in used && it.type == want.type }
            val best = free.maxByOrNull { PET_TIERS.indexOf(it.tier) * 2 + if (it.held?.contains(want.heldItem) == true) 1 else 0 }
            if (best == null) {
                val taken = used.entries.firstOrNull { it.key.type == want.type }?.value
                val note = if (taken != null) "You need a second $name for this. Your $name is used for ${taken.name}."
                else "You have no $name pet."
                result[slot.key] = ScannedSlot(slot, SlotState.MISSING, null, null, note = note)
                return@forEach
            }
            val wrong = listOfNotNull(
                "it is ${title(best.tier)} and the guide wants ${title(want.tier)}".takeIf { best.tier != want.tier },
                (if (best.held == null) "it holds no item" else "it holds ${title(best.held)}")
                    .takeIf { best.held?.contains(want.heldItem) != true }?.let { "$it and the guide wants ${title(want.heldItem)}" }
            )
            val whose = if (used.keys.any { it.type == want.type }) "Your second $name" else "Your $name"
            result[slot.key] = ScannedSlot(slot, SlotState.MISSING, icon(best.pet), null, best.held, note = "$whose: ${wrong.joinToString(", ")}.")
        }
        return result
    }

    /** A known pet. Compared by identity so two equal pets differ. */
    private class OwnedPetItem(val pet: KnownPet) {
        val type: String = pet.type
        val tier: String = pet.tier
        val held: String? = pet.heldItem
    }

    /** "FOUR_EYED_FISH" to "Four Eyed Fish". */
    private fun title(id: String): String = id.lowercase().split('_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    /**
     * The level of each guide enchant of the slot. The lore is read first because it is what the player sees.
     * The enchant ids Hypixel stores in the item data do not always match the name. They are only used when the lore has
     * no such line. Lore lines list enchants like "Growth VI" or "Looting VII, Prosecute VI, Scavenger VI".
     */
    @Suppress("RegexInFunction") // The pattern holds the enchant name, so it cannot be compiled once.
    private fun levels(slot: GuideSlot, lore: List<String>, byId: Map<String, Int>): Map<String, Int> {
        val text = lore.joinToString("\n")
        return slot.enchants.mapNotNull { enchant ->
            val pattern = Regex("(?:^|, )${Regex.escape(enchant.name)} ([IVXL]+)(?=\\s*(?:,|$))", RegexOption.MULTILINE)
            val level = pattern.find(text)?.groupValues?.get(1)?.let(::fromRoman) ?: byId[enchant.id]
            level?.let { enchant.id to it }
        }.toMap()
    }

    /**
     * The own Magic Find line of the item. That is "+9✯ Magic Find" under "Coins Consumed" on the Crown of Avarice and
     * "+45.6✯ Magic Find" under the Mythological bestiary tiers on the Daedalus Blade. Only lines that start with the
     * number count so "Grants +1✯ Magic Find against ..." is skipped. The symbol after the number changes with the
     * resource pack so any characters are allowed there.
     */
    private fun magicFind(slot: GuideSlot, lore: List<String>): String? {
        if (!slot.loreMagicFind) return null
        return lore.firstNotNullOfOrNull { LORE_MAGIC_FIND.find(it.trim())?.groupValues?.get(1) }
    }

    internal val LORE_MAGIC_FIND = Regex("""^\+([0-9]*\.?[0-9]+)\S* Magic Find""")

    private fun fromRoman(text: String): Int? {
        val values = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50)
        var total = 0
        text.forEachIndexed { i, c ->
            val value = values[c] ?: return null
            val after = text.getOrNull(i + 1)?.let { values[it] } ?: 0
            total += if (value < after) -value else value
        }
        return total.takeIf { it > 0 }
    }

    /**
     * On Hypixel the server type from the Hypixel location packet decides. [World.isInSkyblock] reads the scoreboard title
     * and can still say SkyBlock in a lobby. It is only used off Hypixel.
     */
    fun onSkyblock(): Boolean = if (HypixelModApi.isOnHypixel) HypixelModApi.isOnSkyblock else World.isInSkyblock()

    /**
     * Worn armor and then hotbar and inventory, for [ownedIds].
     */
    private fun liveItems(): List<ItemStack> {
        val player = mc.player ?: return emptyList()
        val armor = ARMOR_SLOTS.map { player.getItemBySlot(it) }
        val inventory = (0 until 36).map { player.inventory.getItem(it) }
        return (armor + inventory).filter { !it.isEmpty }
    }

    /** Reforge, recombobulator and power scroll of a live item. */
    fun upgrades(lookup: ItemLookup): ItemUpgrades = ItemUpgrades(
        lookup.modifier.takeIf { it.isNotEmpty() }?.lowercase(),
        lookup.recombobulated,
        lookup.powerScroll.takeIf { it.isNotEmpty() },
        lookup.displayName.removeFormatting().trim()
    )

    private fun upgrades(item: DisplayItem): ItemUpgrades = ItemUpgrades(
        item.extraAttributes.text("modifier")?.lowercase(),
        item.extraAttributes.text("rarity_upgrades")?.toIntOrNull()?.let { it > 0 } == true,
        item.extraAttributes.text("power_ability_scroll"),
        item.name.removeFormatting().trim()
    )

    private fun sbId(item: DisplayItem): String? = (item.extraAttributes["id"] as? JsonPrimitive)?.content

    private fun enchants(item: DisplayItem): Map<String, Int> {
        val tag = item.extraAttributes["enchantments"] as? JsonObject ?: return emptyMap()
        return tag.mapNotNull { (id, level) -> (level as? JsonPrimitive)?.intOrNull?.let { id to it } }.toMap()
    }

    private fun petInfo(item: DisplayItem): JsonObject? {
        val text = (item.extraAttributes["petInfo"] as? JsonPrimitive)?.content ?: return null
        return runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
    }

    private fun JsonObject.text(key: String): String? = this[key]?.jsonPrimitive?.content
}
