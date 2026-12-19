package net.sbo.mod.utils.events

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents
import net.fabricmc.fabric.api.event.player.AttackEntityCallback
import net.minecraft.world.InteractionResult
import net.sbo.mod.utils.chat.Chat
import net.sbo.mod.utils.events.annotations.SboEvent
import net.sbo.mod.utils.events.impl.entity.EntityHitEvent
import net.sbo.mod.utils.events.impl.entity.EntityLoadEvent
import net.sbo.mod.utils.events.impl.entity.EntityUnloadEvent
import net.sbo.mod.utils.events.impl.game.*
import net.sbo.mod.utils.events.impl.guis.GuiCloseEvent
import net.sbo.mod.utils.events.impl.guis.GuiMouseClickAfter
import net.sbo.mod.utils.events.impl.guis.GuiMouseClickBefore
import net.sbo.mod.utils.events.impl.guis.GuiPostRenderEvent
import kotlin.reflect.KClass

object SBOEvent {
    private val listeners = object : ClassValue<EventListeners>() {
        override fun computeValue(type: Class<*>) = EventListeners(SboEventGeneratedRegistry.eventId(type))
    }

    @Volatile
    private var annotatedListenersReady = false

    private class Listener(
        val callback: (Any) -> Unit,
        val priority: Int,
        val manual: Boolean
    )

    private class ListenerSnapshot(val callbacks: List<Listener>) {
        val hasManualListeners = callbacks.any { it.manual }
    }

    private class EventListeners(val eventId: Int) {
        @Volatile
        var snapshot = ListenerSnapshot(emptyList())
            private set

        @Synchronized
        fun add(listener: Listener) {
            snapshot = ListenerSnapshot((snapshot.callbacks + listener).sortedByDescending { it.priority })
        }

        @Synchronized
        fun remove(listener: Listener) {
            snapshot = ListenerSnapshot(snapshot.callbacks - listener)
        }
    }

    /**
     * Initialize the event system by registering Fabric events to emit custom events.
     * This should be called once during mod initialization.
     */
    fun init() {
        // Keep annotated callbacks in the ordered list for event types with manual listeners.
        SboEventGeneratedRegistry.registerAll()
        annotatedListenersReady = true

        /**
         * World Change Event
         * Fired after the client world changes (e.g., when joining a new world or server).
         */
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register { mc, world ->
            emit(WorldChangeEvent(mc, world))
        }
        /**
         * Disconnect Event
         * Fired when the client disconnects from a server.
         */
        ClientPlayConnectionEvents.DISCONNECT.register { _, client ->
            emit(DisconnectEvent(client))
        }
        /**
         * Game Close Event
         * Fired when the Minecraft client is stopping.
         */
        ClientLifecycleEvents.CLIENT_STOPPING.register { client ->
            emit(GameCloseEvent(client))
        }
        /**
         * Entity Load/Unload Events
         * Fired when an entity is loaded into or unloaded from the client world.
         */
        ClientEntityEvents.ENTITY_LOAD.register { entity, world ->
            emit(EntityLoadEvent(entity, world))
        }
        ClientEntityEvents.ENTITY_UNLOAD.register { entity, world ->
            emit(EntityUnloadEvent(entity, world))
        }
        /**
         * Chat Message Event, then Chat Message Allow Event
         * Fired when a chat message is received; the allow event decides if it is shown.
         * Action bar updates (overlay) come all the time and no feature reads them, so they are skipped.
         */
        ClientReceiveMessageEvents.ALLOW_GAME.register { message, overlay ->
            // Let Fabric deliver local messages to other mods without feeding them back into SBO.
            if (overlay || Chat.isOwnMessage) return@register true
            emit(ChatMessageEvent(message))
            val event = ChatMessageAllowEvent(message, true)
            emit(event)
            event.isAllowed
        }

        /**
         * Client Tick Event
         * Fired every game tick (20 times per second) on the client.
         */
        ClientTickEvents.START_CLIENT_TICK.register { client ->
            emit(TickEvent(client))
        }


        ScreenEvents.AFTER_INIT.register { client, screen, _, _ ->
            /**
             * GUI Close Event
             * Fired when a GUI screen is closed.
             */
            ScreenEvents.remove(screen).register {
                emit(GuiCloseEvent(client, screen))
            }

            /** GUI Post Render Event
             * Fired after a GUI screen is rendered.
             */
            ScreenEvents.afterExtract(screen).register { renderScreen, drawContext, mouseX, mouseY, _ ->
                emit(GuiPostRenderEvent(renderScreen, drawContext, mouseX, mouseY))
            }

            /** GUI Mouse Click Event
             * Fired before a mouse click is processed in a GUI screen.
             */
            ScreenMouseEvents.beforeMouseClick(screen).register { s, click ->
                val mouseX = click.x
                val mouseY = click.y
                val button = click.buttonInfo().button
                emit(GuiMouseClickBefore(s, mouseX, mouseY, button))
            }

            /** GUI Mouse Click Event
             * Fired after a mouse click is processed in a GUI screen.
             */
            ScreenMouseEvents.afterMouseClick(screen).register { s, click, consumed ->
                val mouseX = click.x
                val mouseY = click.y
                val button = click.buttonInfo().button
                emit(GuiMouseClickAfter(s, mouseX, mouseY, button))
                consumed
            }
        }

        /**
         * Entity Hit Event
         * Fired when a player hits an entity.
         */
        AttackEntityCallback.EVENT.register { player, world, _, entity, _ ->
            emit(EntityHitEvent(player, world, entity))
            InteractionResult.PASS
        }
    }

    /** Register a listener for a specific event type. Returns an unregister function. */
    fun <T : Any> on(eventType: KClass<T>, priority: Int = SboEvent.Priority.NORMAL, callback: (T) -> Unit): () -> Unit {
        val eventListeners = listeners[eventType.java]
        @Suppress("UNCHECKED_CAST")
        val listener = Listener(callback as (Any) -> Unit, priority, manual = true)
        eventListeners.add(listener)
        return { eventListeners.remove(listener) }
    }

    internal fun <T : Any> onAnnotated(eventType: KClass<T>, priority: Int, callback: (T) -> Unit) {
        @Suppress("UNCHECKED_CAST")
        val listener = Listener(callback as (Any) -> Unit, priority, manual = false)
        listeners[eventType.java].add(listener)
    }

    /** Emit an event to all registered listeners. */
    fun emit(event: Any) {
        val eventListeners = listeners[event.javaClass]
        val useDirectDispatch = annotatedListenersReady
        val snapshot = eventListeners.snapshot
        if (useDirectDispatch && !snapshot.hasManualListeners && eventListeners.eventId >= 0) {
            SboEventGeneratedRegistry.emit(eventListeners.eventId, event)
            return
        }

        // The snapshot keeps the current emission stable if a handler registers or unregisters a listener.
        val callbacks = snapshot.callbacks
        for (i in 0..<callbacks.size) {
            callbacks[i].callback(event)
        }
    }

    /** Convenience inline version for type inference. Returns an unregister function. */
    inline fun <reified T : Any> on(priority: Int = SboEvent.Priority.NORMAL, noinline callback: (T) -> Unit): () -> Unit =
        on(T::class, priority, callback)
}
