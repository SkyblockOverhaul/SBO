package net.sbo.mod.settings.categories

import net.sbo.mod.config.Category
import net.sbo.mod.utils.hubcache.hubIslandFilter

object Performance : Category("Performance") {
    override val description = "The Chunk Cache keeps the hub loaded. Recommended for Diana: with the whole hub cached, arrow guesses are false less often."
    override val section = "Quality of Life"

    init {
        sub {
            this.title = "Chunk Cache"
        }
    }

    var hubChunkCache by boolean(true) {
        this.name = literal("Chunk Cache")
        this.recommended = true
        this.description = literal("Keeps chunks after the server unloads them, so each chunk loads once per session. Recommended for Diana: arrow guesses see the whole hub and are false less often. Paused while Bobby is on.")
    }

    var chunkCacheAreas by strings("Hub") {
        this.name = literal("Areas")
        depends(::hubChunkCache)
        this.description = literal("The areas to cache, one per line, as written after Area: in the tab list (Hub, The Park). Every area uses memory for the chunks you saw.")
    }

    var chunkCacheWorkEverywhere by boolean(false) {
        this.name = literal("Everywhere")
        this.since = "0.7.2-beta.1"
        depends(::hubChunkCache)
        this.description = literal("Caches every SkyBlock area, Areas then does nothing.")
    }

    var chunkCacheHubIslandOnly by boolean(true) {
        this.name = literal("Hub Island Only")
        this.recommended = true
        depends(::hubChunkCache)
        this.description = literal("In the Hub, only caches the Hub island, not the islands you see from it. Saves memory, but those islands stop rendering past the server view distance.")
    }

    var chunkCacheRenderHubIslandOnly by observable(boolean(false) {
        this.name = literal("Render Hub Island Only")
        this.recommended = true
        this.description = literal("In the Hub, only renders the Hub island and hides most of the islands around it. Better performance, works without Chunk Cache.")
    }) { _, enabled -> hubIslandFilter.settingChanged(enabled) }

    var chunkCacheAboveServerOnly by boolean(false) {
        this.name = literal("Above Server Distance Only")
        depends(::hubChunkCache)
        this.description = literal("Only runs while your render distance is higher than the server one (8 on Hypixel). Saves a bit of performance.")
    }

    var chunkCachePersistent by boolean(false) {
        this.name = literal("Save to Disk")
        this.since = "0.8.1-beta.4"
        depends(::hubChunkCache)
        this.description = literal("Saves the cached chunks to disk and loads them when you join that area again, so far chunks show without visiting them again. Uses disk space. Chunks will appear as they load from the disk in background with low priority, might not be instant when joining a world first time in that session.")
    }

    var chunkCacheBudgetMs by int(16) {
        this.range = 0..20
        this.slider = true
        this.name = literal("Chunk Install Budget (ms)")
        depends(::hubChunkCache)
        this.since = "0.9.0"
        this.description = literal("Limits time per tick for background chunk loading and missing-light retries. Fresh replacements always run immediately. Higher values load terrain faster but may cause stutters. Set to 0 for unlimited time.")
    }
}
