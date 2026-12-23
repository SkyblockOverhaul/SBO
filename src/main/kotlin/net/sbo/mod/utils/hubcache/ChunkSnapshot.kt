package net.sbo.mod.utils.hubcache

import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.SectionPos
import net.minecraft.nbt.ByteArrayTag
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtOps
import net.minecraft.world.level.ChunkPos
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.chunk.DataLayer
import net.minecraft.world.level.chunk.LevelChunk
import net.minecraft.world.level.chunk.LevelChunkSection
import net.minecraft.world.level.chunk.PalettedContainerFactory
import net.minecraft.world.level.levelgen.Heightmap
import java.util.Arrays

/**
 * In-memory copy of a real chunk: blocks, light, heightmaps and block entities. Not bound to a level, so a
 * chunk seen on one Hub server can be shown again on any other Hub server of the same connection.
 * Never changed after [capture].
 */
class ChunkSnapshot private constructor(
    private val minSectionY: Int,
    /** Null for sections that are only air. */
    private val sections: Array<LevelChunkSection?>,
    val minLightSection: Int,
    /** One entry per light section, starting at [minLightSection]. Never null. */
    val blockLight: Array<DataLayer>,
    val skyLight: Array<DataLayer>,
    private val heightmaps: Map<Heightmap.Types, LongArray>,
    private val blockEntities: List<CompoundTag>,
    private val uniquePositions: Boolean,
) {
    fun createChunk(level: ClientLevel, chunkX: Int, chunkZ: Int): FakeChunk? {
        if (level.sectionsCount != sections.size || level.minSectionY != minSectionY) return null

        // LevelChunk fills the null (air) sections in place, so it gets its own array.
        val chunk = FakeChunk(level, ChunkPos(chunkX, chunkZ), sections.copyOf())
        for ((type, data) in heightmaps) chunk.setHeightmap(type, data)
        // Finish promotion on the client thread before rendering can access the chunk.
        if (uniquePositions) {
            for (tag in blockEntities) {
                chunk.promotePendingBlockEntity(BlockEntity.getPosFromTag(chunk.pos, tag), tag)
            }
        } else {
            // Disk data can contain duplicate positions. Let vanilla resolve them before promotion.
            for (tag in blockEntities) chunk.setBlockEntityNbt(tag)
            for (pos in chunk.blockEntitiesPos) chunk.getBlockEntity(pos)
        }
        return chunk
    }

    /**
     * Writes this snapshot for [ChunkCacheDisk]. Block states and biomes are saved by name, so the file does not
     * depend on the ids of one connection. Not thread safe for one snapshot, [ChunkCacheDisk] uses one thread.
     *
     * @param factory Codecs of the connection the snapshot was captured on.
     */
    fun toTag(factory: PalettedContainerFactory): CompoundTag {
        val tag = CompoundTag()
        tag.putInt(MIN_SECTION_Y, minSectionY)
        tag.putInt(SECTION_COUNT, sections.size)

        val sectionList = ListTag()
        for (i in sections.indices) {
            val section = sections[i] ?: continue
            val sectionTag = CompoundTag()
            sectionTag.putInt(INDEX, i)
            sectionTag.put(BLOCK_STATES, factory.blockStatesContainerCodec().encodeStart(NbtOps.INSTANCE, section.states).getOrThrow())
            sectionTag.put(BIOMES, factory.biomeContainerCodec().encodeStart(NbtOps.INSTANCE, section.biomes).getOrThrow())
            sectionList.add(sectionTag)
        }
        tag.put(SECTIONS, sectionList)

        tag.putInt(MIN_LIGHT_SECTION, minLightSection)
        tag.put(BLOCK_LIGHT, lightToTag(blockLight))
        tag.put(SKY_LIGHT, lightToTag(skyLight))

        val heightmapTag = CompoundTag()
        for ((type, data) in heightmaps) heightmapTag.putLongArray(type.serializedName, data)
        tag.put(HEIGHTMAPS, heightmapTag)

        val blockEntityList = ListTag()
        blockEntityList.addAll(blockEntities)
        tag.put(BLOCK_ENTITIES, blockEntityList)
        return tag
    }

    companion object {
        private const val MIN_SECTION_Y = "MinSectionY"
        private const val SECTION_COUNT = "SectionCount"
        private const val SECTIONS = "Sections"
        private const val INDEX = "Index"
        private const val BLOCK_STATES = "BlockStates"
        private const val BIOMES = "Biomes"
        private const val MIN_LIGHT_SECTION = "MinLightSection"
        private const val BLOCK_LIGHT = "BlockLight"
        private const val SKY_LIGHT = "SkyLight"
        private const val HEIGHTMAPS = "Heightmaps"
        private const val BLOCK_ENTITIES = "BlockEntities"

        private val DARK = DataLayer(0)
        private val LIT = DataLayer(15)

        /**
         * Copies [chunk] (client thread only). Returns null when the server did not send its light yet,
         * a copy without light would render black.
         */
        fun capture(chunk: LevelChunk): ChunkSnapshot? {
            val level = chunk.level
            val pos = chunk.pos
            val lightEngine = level.lightEngine
            if (!lightEngine.lightOnInColumn(SectionPos.getZeroNode(pos.x(), pos.z()))) return null

            val chunkSections = chunk.sections
            val sections = arrayOfNulls<LevelChunkSection>(chunkSections.size)
            for (i in chunkSections.indices) {
                val section = chunkSections[i]
                if (!section.hasOnlyAir()) sections[i] = section.copy()
            }

            val minLightSection = lightEngine.minLightSection
            val lightCount = lightEngine.maxLightSection - minLightSection
            val blockListener = lightEngine.getLayerListener(LightLayer.BLOCK)
            val skyListener = lightEngine.getLayerListener(LightLayer.SKY)
            val blockLight = Array(lightCount) { i ->
                compact(blockListener.getDataLayerData(SectionPos.of(pos, minLightSection + i))) ?: DARK
            }
            val skyLight = arrayOfNulls<DataLayer>(lightCount)
            for (i in 0..<lightCount) {
                skyLight[i] = compact(skyListener.getDataLayerData(SectionPos.of(pos, minLightSection + i)))
            }

            val heightmaps = HashMap<Heightmap.Types, LongArray>()
            for ((type, heightmap) in chunk.heightmaps) heightmaps[type] = heightmap.rawData.copyOf()

            val registries = level.registryAccess()
            val entities = chunk.blockEntities.values
            // Vanilla promotes pending tags and removes stale entries during lookup.
            val direct = chunk.pendingBlockEntities.isEmpty() && entities.none { it.isRemoved }
            val blockEntities = if (direct) {
                entities.map { entity ->
                    entity.saveWithFullMetadata(registries).apply { putBoolean("keepPacked", false) }
                }
            } else {
                chunk.blockEntitiesPos.mapNotNull { chunk.getBlockEntityNbtForSaving(it, registries) }
            }

            return ChunkSnapshot(
                chunk.minSectionY, sections, minLightSection, blockLight, fillSkyLight(skyLight), heightmaps, blockEntities,
                uniquePositions = direct
            )
        }

        /**
         * Reads a snapshot written by [toTag]. Returns null when a part is missing or a block state or biome is
         * unknown to this game, the chunk then loads from the server again.
         *
         * @param factory Codecs of the connection the snapshot is used on.
         */
        fun fromTag(tag: CompoundTag, factory: PalettedContainerFactory): ChunkSnapshot? {
            val minSectionY = tag.getInt(MIN_SECTION_Y).orElse(null) ?: return null
            val sectionCount = tag.getInt(SECTION_COUNT).orElse(null) ?: return null
            if (sectionCount !in 1..MAX_SECTIONS) return null

            val sections = arrayOfNulls<LevelChunkSection>(sectionCount)
            for (entry in tag.getListOrEmpty(SECTIONS)) {
                val sectionTag = entry as? CompoundTag ?: return null
                val index = sectionTag.getInt(INDEX).orElse(-1)
                if (index !in sections.indices) return null
                val statesTag = sectionTag.get(BLOCK_STATES) ?: return null
                val biomesTag = sectionTag.get(BIOMES) ?: return null
                val states = factory.blockStatesContainerCodec().parse(NbtOps.INSTANCE, statesTag).result().orElse(null) ?: return null
                val biomes = factory.biomeContainerCodec().parse(NbtOps.INSTANCE, biomesTag).result().orElse(null) ?: return null
                sections[index] = LevelChunkSection(states, biomes)
            }

            val minLightSection = tag.getInt(MIN_LIGHT_SECTION).orElse(null) ?: return null
            val blockLight = lightFromTag(tag.getListOrEmpty(BLOCK_LIGHT)) ?: return null
            val skyLight = lightFromTag(tag.getListOrEmpty(SKY_LIGHT)) ?: return null
            if (blockLight.size != skyLight.size) return null

            val heightmaps = HashMap<Heightmap.Types, LongArray>()
            val heightmapTag = tag.getCompoundOrEmpty(HEIGHTMAPS)
            for (type in Heightmap.Types.entries) {
                heightmapTag.getLongArray(type.serializedName).ifPresent { heightmaps[type] = it }
            }

            val blockEntities = tag.getListOrEmpty(BLOCK_ENTITIES).mapNotNull { it as? CompoundTag }

            return ChunkSnapshot(minSectionY, sections, minLightSection, blockLight, skyLight, heightmaps, blockEntities, uniquePositions = false)
        }

        /** More than any dimension can have, guards against broken files. */
        private const val MAX_SECTIONS = 4096

        /** One byte array per layer: one byte for a layer that has the same level everywhere, else all 2048 bytes. */
        private fun lightToTag(layers: Array<DataLayer>): ListTag {
            val list = ListTag()
            for (layer in layers) {
                val bytes = when {
                    layer === DARK -> byteArrayOf(0)
                    layer === LIT -> byteArrayOf(15)
                    layer.isDefinitelyHomogenous() -> byteArrayOf(layer.get(0, 0, 0).toByte())
                    else -> layer.data.copyOf()
                }
                list.add(ByteArrayTag(bytes))
            }
            return list
        }

        private fun lightFromTag(list: ListTag): Array<DataLayer>? {
            val layers = arrayOfNulls<DataLayer>(list.size)
            for (i in list.indices) {
                val bytes = (list[i] as? ByteArrayTag)?.asByteArray()?.orElse(null) ?: return null
                layers[i] = when (bytes.size) {
                    1 -> when (val value = bytes[0].toInt()) {
                        0 -> DARK
                        15 -> LIT
                        in 1..14 -> DataLayer(value)
                        else -> return null
                    }
                    DataLayer.SIZE -> compact(DataLayer(bytes))
                    else -> return null
                }
            }
            @Suppress("UNCHECKED_CAST")
            return layers as Array<DataLayer>
        }

        /** Copies a light layer, or shares one instance when the whole section has the same level. */
        private fun compact(layer: DataLayer?): DataLayer? {
            if (layer == null) return null
            if (layer.isDefinitelyFilledWith(0)) return DARK
            if (layer.isDefinitelyFilledWith(15)) return LIT
            if (layer.isDefinitelyHomogenous()) return layer.copy()

            return uniformLayer(layer.data, DataLayer.SIZE) ?: layer.copy()
        }

        private fun uniformLayer(data: ByteArray, length: Int): DataLayer? {
            val first = data[0]
            val value = first.toInt() and 15
            if (value != first.toInt() shr 4 and 15) return null
            // Equal adjacent ranges mean every byte matches the first.
            if (!Arrays.equals(data, 0, length - 1, data, 1, length)) return null
            return when (value) {
                0 -> DARK
                15 -> LIT
                else -> DataLayer(value)
            }
        }

        /**
         * The server leaves out skylight sections that equal the one above. Fill them in from the top:
         * fully lit above the highest section, otherwise the bottom layer of the section above.
         */
        private fun fillSkyLight(skyLight: Array<DataLayer?>): Array<DataLayer> {
            var fill: DataLayer = LIT
            for (i in skyLight.indices.reversed()) {
                val layer = skyLight[i]
                if (layer != null) {
                    if (i > 0 && skyLight[i - 1] == null) fill = floodDown(layer)
                } else {
                    skyLight[i] = fill
                }
            }
            @Suppress("UNCHECKED_CAST")
            return skyLight as Array<DataLayer>
        }

        private fun floodDown(above: DataLayer): DataLayer {
            if (above === DARK || above === LIT || above.isDefinitelyHomogenous()) return above
            val aboveData = above.data
            // The bottom y layer of a section is its first 128 bytes, repeat it for all 16 layers.
            uniformLayer(aboveData, 128)?.let { return it }
            val below = ByteArray(DataLayer.SIZE)
            for (y in 0..<16) System.arraycopy(aboveData, 0, below, y * 128, 128)
            return DataLayer(below)
        }
    }
}
