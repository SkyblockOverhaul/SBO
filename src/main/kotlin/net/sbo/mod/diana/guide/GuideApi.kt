package net.sbo.mod.diana.guide

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import net.sbo.mod.diana.guide.menus.KnownPet
import net.sbo.mod.diana.guide.menus.PetReader
import net.sbo.mod.profileviewer.ViewedProfile
import net.sbo.mod.utils.time.TimeUtil

/**
 * The guide data from the SBO profile (the Hypixel API through the SBO backend). It is loaded when the guide opens and
 * with the refresh button. The menu reads update it right away. Whichever of the two is newer counts, see [fresher].
 *
 * @property dataAt when Hypixel was asked for the profile
 * @property bestiary Diana mob key like "minos_hunter" to its Bestiary tier
 * @property perks Mythological Ritual perk key like "dianas_favor" to its level
 * @property tracking tracking source id of the backend like "goldenFleece" to the Tracking it gives
 * @property pets the pets of the player with rarity and held item
 * @property magicalPower the Magical Power of the accessory bag
 * @property skills skill name in lower case like "combat" to its level. Null while the skills API is off
 */
internal object GuideApi {
    @Volatile
    var dataAt: Long? = null
        private set

    @Volatile
    var bestiary: Map<String, Int>? = null
        private set

    @Volatile
    var perks: Map<String, Int>? = null
        private set

    @Volatile
    var tracking: Map<String, Double>? = null
        private set

    @Volatile
    var skills: Map<String, Int>? = null
        private set

    /** The pets of the SBO profile. Empty before the first load. */
    @Volatile
    var profilePets: List<KnownPet> = emptyList()
        private set

    /** The index of the summoned pet in [profilePets]. */
    @Volatile
    var profileActivePet: Int? = null
        private set

    /** True after the first SBO profile load of this session. */
    @Volatile
    var loaded = false
        private set

    /** The newest pets of SBO profile, Pets menu and chat, see [PetReader.merged]. Null before the first profile load. */
    val pets: List<KnownPet>?
        get() = if (loaded) PetReader.merged(profilePets, profileActivePet, dataAt).pets else null

    @Volatile
    var magicalPower: Int? = null
        private set

    fun update(loaded: ViewedProfile) {
        val diana = loaded.stats["diana"]?.get("")
        bestiary = levels(diana?.get("dianaBestiary"))
        perks = levels(diana?.get("dianaPerks"))
        tracking = loaded.tracking?.sources?.associate { it.id to it.value }
        skills = loaded.general?.skills?.mapValues { it.value.level }
        val (pets, active) = GearScan.pets(loaded.items)
        profilePets = pets
        profileActivePet = active
        magicalPower = loaded.general?.magicalPower
        dataAt = loaded.dataAt ?: TimeUtil.currentTimeMillis()
        this.loaded = true
    }

    /** True when the profile data is there and newer than a menu read at [menuReadAt]. */
    fun fresher(menuReadAt: Long?): Boolean {
        val at = dataAt ?: return false
        return menuReadAt == null || at > menuReadAt
    }

    private fun levels(value: JsonElement?): Map<String, Int>? =
        (value as? JsonObject)?.mapNotNull { (key, level) -> (level as? JsonPrimitive)?.intOrNull?.let { key to it } }?.toMap()
}
