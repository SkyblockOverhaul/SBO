package net.sbo.mod.utils.render

/** Tracks changes to glyph metrics on the client thread, including changes to an existing Font. */
internal object FontMetrics {
    var generation = 0
        private set

    @JvmStatic
    fun invalidate() {
        generation++
    }
}
