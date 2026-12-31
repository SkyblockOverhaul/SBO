package net.sbo.mod.test

import net.sbo.mod.utils.overlay.ToastKind
import net.sbo.mod.utils.overlay.ToastMessage
import net.sbo.mod.utils.overlay.ToastQueue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ToastQueueTest {
    private fun toast(message: String) = ToastMessage(message, ToastKind.INFO, "SBO", 5000)

    @Test
    fun `two toasts at once are both shown, once`() {
        val queue = ToastQueue()
        queue.add(toast("update"), 0)
        queue.add(toast("cake"), 0)
        assertEquals(listOf(toast("update"), toast("cake")), queue.start(0))
        assertEquals(emptyList<ToastMessage>(), queue.start(1))
    }

    @Test
    fun `a toast that waits or is on screen is not added again`() {
        val queue = ToastQueue()
        queue.add(toast("a"), 0)
        queue.add(toast("a"), 0)
        assertEquals(listOf(toast("a")), queue.start(0))
        queue.add(toast("a"), 4999)
        assertEquals(emptyList<ToastMessage>(), queue.start(4999))
        queue.add(toast("a"), 5000)
        assertEquals(listOf(toast("a")), queue.start(5000))
    }

    @Test
    fun `toasts interrupted by a loading texture pack are shown again before the others`() {
        val queue = ToastQueue()
        queue.add(toast("done"), 0)
        queue.start(0)
        queue.add(toast("cut off"), 3000)
        queue.start(3000)
        queue.hold(6000)
        queue.add(toast("new"), 6500)
        queue.hold(7000)
        assertEquals(listOf(toast("cut off"), toast("new")), queue.start(9000))
        queue.hold(14_000)
        assertEquals(emptyList<ToastMessage>(), queue.start(14_000))
    }

    @Test
    fun `more toasts than fit wait for room`() {
        val queue = ToastQueue()
        repeat(7) { queue.add(toast("$it"), 0) }
        assertEquals(List(5) { toast("$it") }, queue.start(0))
        assertEquals(emptyList<ToastMessage>(), queue.start(4999))
        assertEquals(listOf(toast("5"), toast("6")), queue.start(5000))
    }
}
