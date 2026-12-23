package net.sbo.mod.test

import net.minecraft.core.BlockPos
import net.minecraft.core.SectionPos
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.chunk.DataLayer
import net.minecraft.world.level.chunk.LightChunkGetter
import net.minecraft.world.level.lighting.LevelLightEngine
import net.sbo.mod.mixinbase.MixinHealth
import net.sbo.mod.mixinbase.SBOMixinPlugin
import net.sbo.mod.utils.hubcache.FakeLightExt
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.spongepowered.asm.mixin.MixinEnvironment
import org.spongepowered.asm.mixin.transformer.IMixinTransformer

// Taken from https://github.com/hannibal002/SkyHanni/blob/5bbf2d1cc23a58553d7602a29d1a90f4eb94e3d7/src/test/java/at/hannibal2/skyhanni/test/MixinTest.kt#L9

/**
 * Audits mixins to ensure their validity without launching a full Minecraft client.
 * Implementation inspired by [Skyblocker](https://github.com/SkyblockerMod/Skyblocker).
 */
class MixinTest {

    @Test
    fun `fake light columns preserve section bounds and fall back to vanilla after removal`() {
        val engine = LevelLightEngine(object : LightChunkGetter {
            override fun getLevel() = EmptyBlockGetter.INSTANCE
            override fun getChunkForLighting(x: Int, z: Int) = null
        }, true, true)
        val key = SectionPos.getZeroNode(-2, 3)
        val neighbor = SectionPos.getZeroNode(-1, 3)
        val pos = BlockPos(-17, -18, 50)
        for (type in listOf(LightLayer.BLOCK, LightLayer.SKY)) {
            val listener = engine.getLayerListener(type)
            val fake = listener as FakeLightExt
            val vanilla = listener.getLightValue(pos)
            val bottom = DataLayer(4).apply { set(15, 14, 2, 9) }
            val top = DataLayer(7)
            fake.sbo_setFakeLightColumn(key, FakeLightExt.Column(-2, arrayOf(bottom, top)))
            fake.sbo_setFakeLightColumn(neighbor, FakeLightExt.Column(-1, arrayOf(top)))
            Assertions.assertSame(bottom, listener.getDataLayerData(SectionPos.of(-2, -2, 3)))
            Assertions.assertSame(top, listener.getDataLayerData(SectionPos.of(-2, -1, 3)))
            Assertions.assertEquals(9, listener.getLightValue(pos))
            Assertions.assertNull(listener.getDataLayerData(SectionPos.of(-2, -3, 3)))
            Assertions.assertNull(listener.getDataLayerData(SectionPos.of(-2, 0, 3)))

            fake.sbo_setFakeLightColumn(key, FakeLightExt.Column(-2, arrayOf(top)))
            Assertions.assertEquals(7, listener.getLightValue(pos))
            Assertions.assertNull(listener.getDataLayerData(SectionPos.of(-2, -1, 3)))
            fake.sbo_removeFakeLightColumn(key)
            Assertions.assertEquals(vanilla, listener.getLightValue(pos))
            Assertions.assertSame(top, listener.getDataLayerData(SectionPos.of(-1, -1, 3)))
            fake.sbo_removeFakeLightColumn(neighbor)
            Assertions.assertNull(listener.getDataLayerData(SectionPos.of(-1, -1, 3)))
        }
    }

    @Test
    fun `the portal hooks are applied to keyboard input and movement collision resolution`() {
        val keyboard = Class.forName("net.minecraft.client.player.KeyboardInput", false, javaClass.classLoader)
        Assertions.assertTrue(keyboard.declaredMethods.any { it.name.contains("sbo\$blockPortalAccess") })
        val entity = Class.forName("net.minecraft.world.entity.Entity", false, javaClass.classLoader)
        Assertions.assertTrue(entity.declaredMethods.any { it.name.contains("sbo\$avoidPortals") })
    }

    @Test
    fun `mixins load successfully`() {
        val environment = MixinEnvironment.getCurrentEnvironment()
        Assertions.assertInstanceOf(IMixinTransformer::class.java, environment.activeTransformer)
        environment.audit()
        Assertions.assertEquals(emptyList<MixinHealth.FailedHook>(), MixinHealth.failedHooks())
    }

    @Test
    fun `mixin discovery is successful`() {
        val classLoader = javaClass.classLoader
        val discovered = SBOMixinPlugin().mixins
        Assertions.assertTrue(discovered.isNotEmpty()) {
            "Mixin discovery returned nothing, so this test would pass without inspecting a single mixin. " +
                "SBOMixinPlugin resolves them relative to its own code source, " +
                "which the mixinTest classpath has to expose."
        }
        discovered.forEach { mixin ->
            val path = "$MIXIN_PACKAGE_PATH/${mixin.replace('.', '/')}.class"
            checkNotNull(classLoader.getResource(path)) {
                "Mixin $mixin was discovered but $path is not on the classpath"
            }
        }
    }

    companion object {
        private const val MIXIN_PACKAGE_PATH = "net/sbo/mod/mixin"
    }
}

