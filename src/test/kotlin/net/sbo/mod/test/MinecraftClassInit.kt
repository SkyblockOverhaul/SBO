package net.sbo.mod.test

import org.junit.jupiter.api.extension.BeforeAllCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * Loads the Minecraft class Util once before any test class starts.
 * Util and Mth each need the other to finish loading first.
 * Two test threads that load them at the same time wait on each other forever, and the test task hangs.
 * Loading Util on one thread first also loads Mth on that thread.
 * Registered for every test class through META-INF/services with extension autodetection.
 */
class MinecraftClassInit : BeforeAllCallback {
    override fun beforeAll(context: ExtensionContext) {
        load(context.requiredTestClass.classLoader)
    }

    private companion object {
        private val lock = Any()

        @Volatile
        private var loaded = false

        fun load(loader: ClassLoader) {
            if (loaded) return
            synchronized(lock) {
                if (loaded) return
                Class.forName("net.minecraft.util.Util", true, loader)
                loaded = true
            }
        }
    }
}
