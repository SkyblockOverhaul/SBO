package net.sbo.mod.diana.guide

import net.sbo.mod.utils.data.LocalStore
import net.sbo.mod.utils.data.retryFileAccess
import org.slf4j.LoggerFactory
import java.nio.file.AccessDeniedException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal class ProfileWrites(
    private val persist: (LocalStore, String, String) -> Unit = LocalStore::writeProfile,
) : AutoCloseable {
    companion object {
        val shared = ProfileWrites()
    }

    private data class Target(val store: LocalStore, val key: String)
    private class Snapshot(val text: String)

    private val pending = ConcurrentHashMap<Target, Snapshot>()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "SBO profile saves").apply { isDaemon = true } }

    fun read(store: LocalStore, key: String): String? = try {
        pending[Target(store, key)]?.text ?: store.readSnapshot()[key]
    } catch (e: AccessDeniedException) {
        store.reportAccessDenied(e)
        null
    }

    @Synchronized
    fun save(store: LocalStore, key: String, text: String) {
        val target = Target(store, key)
        val snapshot = Snapshot(text)
        pending[target] = snapshot
        if (worker.isShutdown) write(target, snapshot)
        else worker.execute { write(target, snapshot) }
    }

    private fun write(target: Target, snapshot: Snapshot) {
        try {
            retryFileAccess {
                if (pending[target] !== snapshot) return
                persist(target.store, target.key, snapshot.text)
            }
            // A newer save may have arrived during I/O, even with identical contents.
            pending.remove(target, snapshot)
        } catch (e: AccessDeniedException) {
            target.store.reportAccessDenied(e)
        } catch (e: Exception) {
            LoggerFactory.getLogger("sbo").error("Could not persist guide profile data", e)
        }
    }

    @Synchronized
    override fun close() {
        worker.close()
        // Retry failed saves once. Late close listeners save synchronously after the queue drains.
        pending.forEach { (target, snapshot) -> write(target, snapshot) }
    }
}
