package net.sbo.mod.test

import net.sbo.mod.utils.http.HttpRequestHandle
import net.sbo.mod.utils.http.HttpResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class HttpRequestHandleTest {
    @Test
    fun deliversOutsideLockInEitherOrder() {
        val response = HttpResponse(200, "OK", null)
        val failure = Exception("failed")
        for (completeFirst in listOf(true, false)) {
            val handle = HttpRequestHandle()
            val received = mutableListOf<Any>()
            fun receive(value: Any) {
                assertFalse(Thread.holdsLock(handle))
                received.add(value)
            }
            if (completeFirst) handle.complete(response)
            handle.result {
                receive(it)
                handle.fail(failure)
            }.error(::receive)
            if (!completeFirst) handle.complete(response)
            assertEquals(listOf<Any>(response, failure), received)
        }
    }

    @Test
    fun concurrentRegistrationAndCompletionDeliverOnce() {
        val response = HttpResponse(200, "OK", null)
        Executors.newSingleThreadExecutor().use { executor ->
            val start = CyclicBarrier(2)
            repeat(100) {
                val handle = HttpRequestHandle()
                val calls = AtomicInteger()
                val completion = executor.submit {
                    start.await()
                    handle.complete(response)
                }
                start.await()
                handle.result { calls.incrementAndGet() }
                completion.get()
                assertEquals(1, calls.get())
            }
        }
    }
}
