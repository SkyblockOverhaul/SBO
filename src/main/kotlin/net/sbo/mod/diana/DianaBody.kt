package net.sbo.mod.diana

/**
 * One client-side model. Ages start when we actually observe it, including after enabling the
 * filter mid-fight. A missing tag can't prove a ghost while the server is still updating the body.
 */
internal class DianaBody<S : Any>(val id: Int, val type: String, firstTick: Int) {
    private var x = Double.NaN
    private var y = Double.NaN
    private var z = Double.NaN
    private var health = Float.NaN
    private var yaw = Float.NaN
    private var pitch = Float.NaN
    private var head = Float.NaN
    private var tick = firstTick
    private var moved = firstTick
    private var healthChanged = firstTick
    private var active = firstTick
    private var supported = firstTick
    private var nearby = firstTick
    private var lastMatch = firstTick
    private var matched = false
    private var previous: S? = null
    private var score = Double.MAX_VALUE

    var stand: S? = null
        private set
    var hidden = false
        private set
    val movementAge get() = tick - moved
    val healthAge get() = tick - healthChanged
    val matchAge get() = if (matched) tick - lastMatch else null
    val idleAge get() = tick - active
    val missingAge get() = tick - supported
    val suspect get() = idleAge >= SPAWN_GRACE && missingAge >= (if (matched) LOST_TAG_GRACE else SPAWN_GRACE)

    fun begin(now: Int, px: Double, py: Double, pz: Double, hp: Float, yRot: Float, xRot: Float, headRot: Float, protected: Boolean) {
        tick = now
        if (x != px || y != py || z != pz) moved = now
        if (health != hp) healthChanged = now
        if (protected || moved == now || healthChanged == now || yaw != yRot || pitch != xRot || head != headRot) active = now
        x = px
        y = py
        z = pz
        health = hp
        yaw = yRot
        pitch = xRot
        head = headRot
        previous = stand
        stand = null
        score = Double.MAX_VALUE
    }

    // Compare only equal types. A trailing tag can stay linked farther away than a new tag.
    private fun cost(tag: S, tagId: Int, tx: Double, ty: Double, tz: Double): Double {
        val dx = tx - x
        val dz = tz - z
        val horizontal = dx * dx + dz * dz
        val dy = ty - y
        if (horizontal > 16.0 || dy !in -1.0..5.0) return Double.MAX_VALUE
        nearby = tick
        val retained = previous === tag
        if (!retained && horizontal > 4.0) return Double.MAX_VALUE
        val heightError = dy - 2.0
        // Prefer a fresh or active contender over a suspected duplicate throughout the two-block acquisition radius.
        return horizontal + heightError * heightError * 0.1 -
            (if (retained) 0.5 else 0.0) - (if (tagId == id + 1) 0.35 else 0.0) +
            (if (suspect) 5.0 else 0.0)
    }

    fun vetoHide() {
        nearby = tick
        hidden = false
    }

    fun finish(canHide: Boolean) {
        if (stand != null) {
            matched = true
            lastMatch = tick
            supported = tick
        }
        hidden = canHide && idleAge >= HIDE_DELAY && tick - nearby >= HIDE_DELAY && missingAge >= HIDE_DELAY
        previous = null
    }

    companion object {
        private const val SPAWN_GRACE = 20
        private const val LOST_TAG_GRACE = 40
        private const val HIDE_DELAY = 100

        /** A stand gets at most one owner. If two bodies are indistinguishable, protect both
         * from suppression but give neither Lootshare credit based on that stand. */
        fun <S : Any> match(bodies: Collection<DianaBody<S>>, type: String, tag: S, id: Int, x: Double, y: Double, z: Double) {
            var best: DianaBody<S>? = null
            var lowest = Double.MAX_VALUE
            var second = Double.MAX_VALUE
            for (body in bodies) {
                if (body.type != type) continue
                val cost = body.cost(tag, id, x, y, z)
                if (cost < lowest) {
                    second = lowest
                    lowest = cost
                    best = body
                } else if (cost < second) {
                    second = cost
                }
            }
            val winner = best ?: return
            if (second - lowest <= 0.15) {
                for (body in bodies) {
                    if (body.type == type && body.cost(tag, id, x, y, z) <= lowest + 0.15) body.supported = body.tick
                }
            } else if (lowest < winner.score) {
                winner.stand = tag
                winner.score = lowest
            }
        }
    }
}
