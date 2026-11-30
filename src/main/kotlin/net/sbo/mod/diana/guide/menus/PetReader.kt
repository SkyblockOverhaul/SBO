package net.sbo.mod.diana.guide.menus

import java.util.regex.Pattern
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen
import net.minecraft.world.item.ItemStack
import net.sbo.mod.SBOKotlin.mc
import net.sbo.mod.diana.guide.GuideApi
import net.sbo.mod.diana.guide.ProfileSaved
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.toFormattedString
import net.sbo.mod.utils.events.Register
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.game.TickEvent
import net.sbo.mod.utils.game.ItemLookup
import net.sbo.mod.utils.time.TimeUtil

/**
 * A pet of the player.
 *
 * @property type the pet id like "GRIFFIN"
 * @property tier the rarity like "LEGENDARY"
 * @property heldItem the held item id like "ANTIQUE_REMEDIES". From a menu or chat it is made from the item name
 * @property uuid the pet uuid when the item carries it
 * @property skinned the pet has a skin. Its name ends with ✦ in menus and chat. Tells two equal pets apart
 */
@Serializable
internal data class KnownPet(
    val type: String,
    val tier: String,
    val heldItem: String? = null,
    val uuid: String? = null,
    val skinned: Boolean = false
)

/**
 * The newest known pets of one profile.
 *
 * @property active the index of the summoned pet in [pets]. Null when none is summoned or it is not known
 * @property at when the pets were last changed by a menu read or a chat line
 */
@Serializable
internal data class PetState(val pets: List<KnownPet> = emptyList(), val active: Int? = null, val at: Long = 0L)

/**
 * Keeps the pets of the player up to date between SBO profile loads. The Pets menu (/pets) is read every few ticks while
 * it is open. Only the pets of the open page are seen. They update the matching pets and pets not on the page stay.
 * The chat lines of summon, Autopet, despawn and held item swap change the summoned pet. A pet added from an item to
 * the menu is added too.
 * Everything is saved per profile in .sbo/pets.json. The newest of SBO profile and these reads wins, see [merged].
 */
internal object PetReader {
    private const val READ_EVERY_TICKS = 10
    private val TITLE = Regex("""^(?:\(\d+/\d+\) )?Pets$""")
    private val SUMMONED = Regex("""^(?:§.)*You summoned your (.+?)(?:§.)*!$""")
    private val AUTOPET = Pattern.compile("""^§cAutopet §eequipped your (.*?) §a§lVIEW RULE$""")
    private val ADDED = Regex("""^(?:§.)*Successfully added (.+?)(?:§.)* to your pet menu!$""")
    private val DESPAWNED = Regex("^You despawned your .+!$")
    private val HOLDING = Regex("^Your pet is now holding (.+)\\.$")
    private val RARITY_CODE = Regex("§([0-9a-fk-or])")
    private val NON_ID_CHARS = Regex("[^A-Z0-9]+")
    private val LEVEL = Regex("""\[Lvl \d+]\s*""")
    private val RARITY_COLORS = mapOf(
        'f' to "COMMON", 'a' to "UNCOMMON", '9' to "RARE", '5' to "EPIC", '6' to "LEGENDARY", 'd' to "MYTHIC"
    )

    private val saved = ProfileSaved("pets.json", serializer<PetState>(), "the pets")

    /** The pet items seen in this session by pet uuid or "TYPE;TIER", for the icon. */
    private val stacks = HashMap<String, ItemStack>()

    private var ticks = 0
    private var lastRead: List<KnownPet>? = null

    /**
     * The indexes of the known pets matched on other pages since the menu opened. A page pet never replaces one of
     * them. The menu has one page per 28 pets like "(2/4) Pets".
     */
    private val otherPages = HashSet<Int>()
    private var page: String? = null

    /** Goes up on every change so an open guide scans the pets again. */
    @Volatile
    var version = 0
        private set

    /**
     * The newest pets. The [profile] pets with [profileActive] count when the SBO profile at [profileAt] is newer than
     * every menu read and chat line. Otherwise the saved pets count.
     */
    fun merged(profile: List<KnownPet>, profileActive: Int?, profileAt: Long?): PetState {
        val state = saved.get()
        if (state == null || profileAt ?: 0L >= state.at) return PetState(profile, profileActive, profileAt ?: 0L)
        return state
    }

    /** The item of a pet seen in this session. */
    fun stack(pet: KnownPet): ItemStack? = pet.uuid?.let { stacks[it] } ?: stacks["${pet.type};${pet.tier}"]

    fun register() {
        Register.onChatMessage(SUMMONED) { _, match -> summoned(match.groupValues[1]) }
        Register.onChatMessageCancelable(AUTOPET) { _, match ->
            summoned(match.group(1))
            true
        }
        Register.onChatMessage(ADDED) { _, match ->
            val pet = petFromName(match.groupValues[1]) ?: return@onChatMessage
            change { state -> state.copy(pets = state.pets + pet) }
        }
        Register.onChatMessage(DESPAWNED, noFormatting = true) { _, _ -> change { it.copy(active = null) } }
        Register.onChatMessage(HOLDING, noFormatting = true) { _, match ->
            val held = itemId(match.groupValues[1])
            change { state ->
                val index = state.active ?: return@change null
                state.copy(pets = state.pets.mapIndexed { i, pet -> if (i == index) pet.copy(heldItem = held) else pet })
            }
        }
    }

    @SboEvent
    fun onTick(event: TickEvent) {
        val screen = mc.screen as? AbstractContainerScreen<*>
        val title = screen?.title?.string?.removeFormatting()?.trim()
        if (screen == null || title == null || !TITLE.matches(title)) {
            ticks = 0
            lastRead = null
            page = null
            otherPages.clear()
            return
        }
        if (title != page) {
            page = title
            lastRead = null
            otherPages += pageClaimed
            pageClaimed = emptySet()
        }
        if (ticks++ % READ_EVERY_TICKS == 0) read(screen)
    }

    /** The known pets matched on the open page. They move to [otherPages] when the page changes. */
    private var pageClaimed: Set<Int> = emptySet()

    /**
     * The pets of the open page update the pets. A pet that is the same as one of the known pets keeps it. The other
     * pets replace a known pet of the same type and rarity that no page pet matched, else they are added. The pet with
     * "Click to despawn" in its lore is the summoned one.
     */
    private fun read(screen: AbstractContainerScreen<*>) {
        val own = mc.player?.inventory
        val read = screen.menu.slots.filter { it.container !== own && !it.item.isEmpty }.mapNotNull { slot ->
            val pet = pet(slot.item) ?: return@mapNotNull null
            stacks[pet.uuid ?: "${pet.type};${pet.tier}"] = slot.item.copy()
            pet to ItemLookup(slot.item).cleanLoreList.any { it.contains("Click to despawn") }
        }
        if (read.isEmpty() || read.map { it.first } == lastRead) return
        lastRead = read.map { it.first }
        change { state ->
            val pets = state.pets.toMutableList()
            val claimed = HashSet<Int>(otherPages)
            val placed = arrayOfNulls<Int>(read.size)
            read.forEachIndexed { r, (pet, _) ->
                val index = pets.indices.firstOrNull { it !in claimed && same(pets[it], pet) } ?: return@forEachIndexed
                claimed += index
                placed[r] = index
            }
            read.forEachIndexed { r, (pet, _) ->
                if (placed[r] != null) return@forEachIndexed
                val index = pets.indices.firstOrNull { it !in claimed && kind(pets[it], pet) && pets[it].skinned == pet.skinned }
                    ?: pets.indices.firstOrNull { it !in claimed && kind(pets[it], pet) }
                if (index != null) pets[index] = pet else pets += pet
                val at = index ?: pets.lastIndex
                claimed += at
                placed[r] = at
            }
            val onPage = placed.filterNotNull().toSet()
            pageClaimed = onPage
            val activeRead = read.indices.firstOrNull { read[it].second }?.let { placed[it] }
            state.copy(pets = pets, active = activeRead ?: state.active?.takeIf { it !in onPage })
        }
    }

    /**
     * "[Lvl 100] Griffin ✦" with the rarity color of the name. The summoned pet becomes the active one. Of two equal
     * pets the one with the same skin state is taken.
     */
    private fun summoned(formatted: String) {
        val pet = petFromName(formatted) ?: return
        change { state ->
            val current = state.active?.let { state.pets.getOrNull(it) }
            if (current != null && kind(current, pet) && current.skinned == pet.skinned) return@change null
            val index = state.pets.indexOfFirst { kind(it, pet) && it.skinned == pet.skinned }
                .takeIf { it >= 0 } ?: state.pets.indexOfFirst { kind(it, pet) }
            if (index >= 0) state.copy(active = index)
            else state.copy(pets = state.pets + pet, active = state.pets.size)
        }
    }

    /**
     * Changes the newest pets with [edit] and saves them. A null from [edit] changes nothing. Without a menu read or chat
     * line since the SBO profile the profile pets are the start. Without saved pets and without a profile load nothing
     * changes. A page of the menu alone would else count as every pet of the player.
     */
    private fun change(edit: (PetState) -> PetState?) {
        if (!GuideApi.loaded && saved.get() == null) return
        val start = merged(GuideApi.profilePets, GuideApi.profileActivePet, GuideApi.dataAt)
        val next = edit(start) ?: return
        saved.set(next.copy(at = TimeUtil.currentTimeMillis()))
        version++
    }

    /** True when both are the same pet. By uuid when both have one, else by type rarity skin and held item. */
    private fun same(a: KnownPet, b: KnownPet): Boolean =
        if (a.uuid != null && b.uuid != null) a.uuid == b.uuid
        else kind(a, b) && a.skinned == b.skinned && a.heldItem == b.heldItem

    /** True when both pets have the same type and rarity. */
    private fun kind(a: KnownPet, b: KnownPet): Boolean = a.type == b.type && a.tier == b.tier

    /** A pet of the menu. From the petInfo of the item when it has one, else from its name and lore. */
    private fun pet(stack: ItemStack): KnownPet? {
        val lookup = ItemLookup(stack)
        lookup.petInfo.takeIf { it.isNotEmpty() }?.let { text ->
            runCatching {
                val info = Json.parseToJsonElement(text).jsonObject
                val type = info["type"]?.jsonPrimitive?.content ?: return@runCatching null
                KnownPet(
                    type,
                    info["tier"]?.jsonPrimitive?.content ?: "COMMON",
                    info["heldItem"]?.jsonPrimitive?.content,
                    info["uuid"]?.jsonPrimitive?.content,
                    info["skin"]?.jsonPrimitive?.content?.isNotEmpty() == true
                )
            }.getOrNull()?.let { return it }
        }
        if (!LEVEL.containsMatchIn(stack.hoverName.string)) return null
        val pet = petFromName(stack.hoverName.toFormattedString()) ?: return null
        val held = lookup.cleanLoreList.map { it.trim() }.firstOrNull { it.startsWith("Held Item:") }?.substringAfter("Held Item:")?.trim()
        return pet.copy(heldItem = held?.let(::itemId))
    }

    /**
     * "§7[Lvl 100] §6Griffin" to a Legendary Griffin. The level is left out in some lines like "§dGriffin §d✦". The
     * first rarity color of the name is the rarity. A ✦ after the name is a skin.
     */
    private fun petFromName(formatted: String): KnownPet? {
        val afterLevel = (if ("]" in formatted) formatted.substringAfter("]") else formatted).ifEmpty { return null }
        val rarity = RARITY_CODE.findAll(afterLevel).map { it.groupValues[1][0] }.firstOrNull { it in RARITY_COLORS }
            ?: return null
        val name = afterLevel.removeFormatting().replace("✦", "").trim()
        if (name.isEmpty()) return null
        return KnownPet(itemId(name), RARITY_COLORS.getValue(rarity), skinned = "✦" in afterLevel)
    }

    /** "Four-Eyed Fish" to "FOUR_EYED_FISH". */
    private fun itemId(name: String): String = name.removeFormatting().trim().uppercase().replace(NON_ID_CHARS, "_").trim('_')
}
