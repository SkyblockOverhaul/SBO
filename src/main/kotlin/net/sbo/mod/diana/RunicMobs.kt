package net.sbo.mod.diana

import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.player.Player
import net.sbo.mod.diana.highlight.MobBodies
import net.sbo.mod.utils.TextUtil.removeFormatting
import net.sbo.mod.utils.chat.ChatUtils.formattedString

internal object RunicMobs {
    private val level = Regex("""\[Lv\d+]""")
    private val purpleLevel = Regex("""§[5d](?:§[k-o])*\[?Lv""")
    private val health = Regex("""[\d,.]+[KMB]?\s*/\s*[\d,.]+[KMB]?\s*[❤♥]""")

    /** The level stays purple even when the mob is hurt. Other parts of a normal tag can also be purple. */
    fun fromName(name: String): Boolean? {
        val plain = name.removeFormatting()
        if (plain.startsWith("Runic ")) return true
        if (!level.containsMatchIn(plain) || !health.containsMatchIn(plain)) return null
        return " Runic " in plain || purpleLevel.containsMatchIn(name)
    }

    /** One snapshot for the debug command. An unmatched mob has no entry. */
    fun detect(entities: Iterable<Entity>): Map<Int, Boolean> {
        val result = mutableMapOf<Int, Boolean>()
        val plates = mutableListOf<MobBodies.Plate>()
        val bodies = mutableListOf<MobBodies.Body>()
        for (entity in entities) {
            if (entity !is LivingEntity || entity is Player && entity.uuid.version() == 4) continue
            val name = entity.customName?.formattedString()
            val runic = name?.let(::fromName)
            if (runic != null) {
                result[entity.id] = runic
                if (entity is ArmorStand) {
                    plates.add(MobBodies.Plate(entity.id, entity.position(), rareMob = RareMob.fromName(name)))
                }
            } else if (entity !is ArmorStand && entity.isAlive) {
                bodies.add(MobBodies.Body(entity.id, entity.position(), rareMob = RareMob.fromName(entity.name.string)))
            }
        }
        for ((plate, body) in MobBodies.match(plates, bodies)) {
            result[body] = result.getValue(plate)
        }
        return result
    }
}
