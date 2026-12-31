package net.sbo.mod.test

import com.google.gson.Gson
import net.sbo.mod.diana.tracker.DropAnnouncer
import net.sbo.mod.diana.tracker.RareDrops
import net.sbo.mod.settings.categories.Drops.MedalDrop
import net.sbo.mod.settings.categories.General
import net.sbo.mod.settings.categories.General.DoubleSoundOrder
import net.sbo.mod.utils.CustomSound
import net.sbo.mod.utils.data.configs.sound.SoundSetting
import net.sbo.mod.utils.data.configs.sound.SoundSettingsData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ArchfiendSoundTest {
    private val item = CustomSound("chimera.wav", 0.6f)
    private val doubled = CustomSound("double.ogg", 0.4f)
    private val deleted = CustomSound("deleted.mp3", 0.8f)
    private val settings = SoundSettingsData(
        archfiendDoubleSound = doubled.name, archfiendDoubleVolume = doubled.volume,
        archfiendDeleteSound = deleted.name, archfiendDeleteVolume = deleted.volume,
    )

    @Test
    fun dropPlaybackUsesTheSoundAndVolumeSelectedInTheGui() {
        val data = SoundSettingsData()
        val drops = RareDrops.rareDrops.map { it.type } + listOf(
            MedalDrop.DAEDALUS_STICK, MedalDrop.MINOS_RELIC, MedalDrop.BRAIDED_GRIFFIN_FEATHER,
        )
        assertEquals(drops.toSet(), SoundSetting.drops.keys)
        val chimera = SoundSetting.drops.getValue(MedalDrop.CHIMERA)
        chimera.sound.set(data, item.name)
        chimera.volume.set(data, item.volume)
        assertEquals(item, CustomSound(data.chimSound, data.chimVolume))
        assertEquals(item, chimera.read(data))
    }

    @Test
    fun oldSettingsKeepTheOriginalDropSound() {
        val old = Gson().fromJson("""{"chimSound":"chimera.wav","chimVolume":0.6}""", SoundSettingsData::class.java)
        assertEquals(DoubleSoundOrder.BEFORE, General.archfiendDoubleSoundOrder)
        for (order in DoubleSoundOrder.entries) {
            assertNull(DropAnnouncer.dropSounds(0, item, old, order))
            assertEquals(item, DropAnnouncer.dropSounds(2, item, old, order)!!.first)
            assertEquals(item, DropAnnouncer.dropSounds(2, item, settings.copy(archfiendDoubleVolume = 0f), order)!!.first)
        }
        assertEquals(settings, Gson().fromJson(Gson().toJson(settings), SoundSettingsData::class.java))
    }

    @Test
    fun secondSoundWaitsForPlaybackToFinish() {
        for (order in DoubleSoundOrder.entries) {
            val sequence = DropAnnouncer.dropSounds(2, item, settings, order)!!
            val started = mutableListOf<CustomSound>()
            lateinit var finish: (Boolean) -> Unit
            sequence.play { sound, done -> started.add(sound); finish = done }
            assertEquals(listOf(if (order == DoubleSoundOrder.AFTER) item else doubled), started)
            finish(true)
            val expected = when (order) {
                DoubleSoundOrder.BEFORE -> listOf(doubled, item)
                DoubleSoundOrder.REPLACE -> listOf(doubled)
                DoubleSoundOrder.AFTER -> listOf(item, doubled)
            }
            assertEquals(expected, started)
        }
    }

    @Test
    fun missingReplacementFallsBackToTheItem() {
        val sequence = DropAnnouncer.dropSounds(2, item, settings, DoubleSoundOrder.REPLACE)!!
        val started = mutableListOf<CustomSound>()
        sequence.play { sound, done -> started.add(sound); done(sound != doubled) }
        assertEquals(listOf(doubled, item), started)
    }

    @Test
    fun normalDeletedAndHelmetOnlyDropsPlayOnce() {
        for (order in DoubleSoundOrder.entries) {
            fun sounds(amount: Int, normal: CustomSound?) = buildList {
                DropAnnouncer.dropSounds(amount, normal, settings, order)?.play { sound, done ->
                    add(sound)
                    done(true)
                }
            }
            assertEquals(listOf(item), sounds(1, item))
            assertEquals(listOf(deleted), sounds(0, item))
            assertEquals(listOf(deleted), sounds(0, null))
            assertEquals(listOf(doubled), sounds(2, null))
            assertEquals(emptyList<CustomSound>(), sounds(1, null))
        }
    }
}
