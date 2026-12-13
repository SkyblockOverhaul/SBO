package net.sbo.mod.utils

/**
 * Data that is only loaded while something needs it, and let go [graceNanos] after nothing does anymore.
 *
 * [refreshNanos]: how long loaded data stays fresh, null when it never gets old. The grace period has to be at least
 * as long, so data that is needed again after it was let go does not ask the backend too early.
 * [retryNanos]: how long a load that failed or never answered waits before the next one.
 */
internal class OnDemandData<T : Any>(
    private val refreshNanos: Long?,
    private val retryNanos: Long,
    private val graceNanos: Long,
    private val load: (onLoaded: (T) -> Unit) -> Unit,
) {
    @Volatile var value: T? = null
        private set

    private var lastNeeded: Long? = null
    private var lastLoad: Long? = null
    private var lastLoadWorked = false
    /** Only the answer to the newest load counts, letting the data go makes every answer on its way too late. */
    private var ticket = 0

    /** Call it regularly: loads the data when it is needed and due, and lets it go when it was not needed for a while. */
    fun update(needed: Boolean, now: Long = System.nanoTime()) {
        val mine = synchronized(this) {
            if (!needed) {
                if (lastNeeded?.let { now - it >= graceNanos } == true) release()
                return
            }
            lastNeeded = now
            if (!isDue(now)) return
            lastLoad = now
            lastLoadWorked = false
            ++ticket
        }
        load { loaded ->
            synchronized(this) {
                if (mine == ticket) {
                    value = loaded
                    lastLoadWorked = true
                }
            }
        }
    }

    /**
     * Whether it is time for the next load. Data that was let go and is needed again only waits for [refreshNanos], the
     * limit on how often it may load.
     */
    private fun isDue(now: Long): Boolean {
        val last = lastLoad ?: return true
        if (!lastLoadWorked) return now - last >= retryNanos
        val wait = refreshNanos ?: return value == null
        return now - last >= wait
    }

    private fun release() {
        value = null
        lastNeeded = null
        ticket++
    }
}
