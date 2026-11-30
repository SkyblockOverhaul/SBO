@file:CommonCode

package net.sbo.mod.utils.time

import net.sbo.mod.utils.events.annotations.CommonCode
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Provides a wall-clock timestamp driven by a monotonic clock and synchronized
 * against an NTP server.
 *
 * The system clock is used only as an initial reference until NTP synchronization
 * completes. After synchronization, System.nanoTime() is used to advance the
 * corrected NTP time, so subsequent system clock changes cannot affect the result.
 */
object TimeUtil {

    private const val NTP_SERVER = "time.cloudflare.com"
    private const val NTP_PORT = 123

    private const val NTP_PACKET_SIZE = 48
    private const val NTP_TIMEOUT_MILLIS = 5_000

    private const val NTP_EPOCH_OFFSET_SECONDS = 2_208_988_800L

    private val started = AtomicBoolean(false)

    @Volatile
    private var ntpSynchronized = false

    @Volatile
    private var ntpSynchronizationFailed = false

    @Volatile
    private var baseNanoTime = System.nanoTime()

    @Suppress("NoWallClockTime") // Initial reference for the monotonic, NTP-corrected clock.
    @Volatile
    private var baseTimeMillis = System.currentTimeMillis()

    /**
     * Estimated network uncertainty of the successful NTP synchronization
     * in milliseconds.
     *
     * This is approximately half the measured round-trip time and is only
     * an estimate, not a guaranteed error bound.
     */
    @Volatile
    var synchronizationUncertaintyMillis: Long = Long.MAX_VALUE
        private set

    /**
     * Whether NTP synchronization has successfully completed.
     */
    val isSynchronized: Boolean
        get() = ntpSynchronized

    /**
     * Whether the NTP synchronization attempt has completed unsuccessfully.
     */
    val synchronizationFailed: Boolean
        get() = ntpSynchronizationFailed

    /**
     * Starts the one-time NTP synchronization.
     *
     * This method returns immediately. The network request runs asynchronously.
     */
    @Suppress("NoThreadConstructor") // This is a one-shot synchronization worker.
    fun start() {
        if (!started.compareAndSet(false, true)) {
            return
        }

        Thread(::synchronize, "SBO Time Synchronization").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1 // one-shot thread, have a little more priority than normal to finish earlier if possible
            start()
        }
    }

    /**
     * Returns the current Unix time in milliseconds.
     *
     * Before NTP synchronization completes, this uses the local system clock
     * only as its initial reference.
     *
     * Once NTP synchronization succeeds, only System.nanoTime() is used to
     * advance the corrected time, so subsequent system clock changes cannot
     * affect the result.
     */
    fun currentTimeMillis(): Long {
        return baseTimeMillis +
            (System.nanoTime() - baseNanoTime) / 1_000_000L
    }

    private fun synchronize() {
        try {
            val result = queryNtpServer()

            val localMidpointNanos =
                result.localSendNanoTime +
                    (result.localReceiveNanoTime - result.localSendNanoTime) / 2L

            val localMidpointMillis =
                localTimeAtNano(localMidpointNanos)

            val correctedMillis =
                localMidpointMillis + result.offsetMillis

            /*
             * Establish the NTP-corrected wall-clock reference at the
             * corresponding monotonic-clock point.
             */
            baseNanoTime = localMidpointNanos
            baseTimeMillis = correctedMillis

            synchronizationUncertaintyMillis =
                result.roundTripMillis / 2L

            ntpSynchronized = true
        } catch (_: Exception) {
            ntpSynchronizationFailed = true
        }
    }

    private fun queryNtpServer(): NtpResult {
        val address = InetAddress.getByName(NTP_SERVER)

        DatagramSocket().use { socket ->
            socket.soTimeout = NTP_TIMEOUT_MILLIS

            val packet = ByteArray(NTP_PACKET_SIZE)

            // NTP version 4, client mode.
            packet[0] = 0x23

            val request = DatagramPacket(
                packet,
                packet.size,
                address,
                NTP_PORT
            )

            // T1: client request transmit time.
            val localSendNanoTime = System.nanoTime()

            socket.send(request)

            val responsePacket = DatagramPacket(
                packet,
                packet.size
            )

            socket.receive(responsePacket)

            // T4: client response receive time.
            val localReceiveNanoTime = System.nanoTime()

            check(responsePacket.length >= NTP_PACKET_SIZE) {
                "Invalid NTP response"
            }

            val buffer = ByteBuffer.wrap(packet)

            // T2: server request receive time.
            val serverReceiveMillis =
                readNtpTimestamp(buffer, 32)

            // T3: server response transmit time.
            val serverTransmitMillis =
                readNtpTimestamp(buffer, 40)

            val localSendMillis =
                localTimeAtNano(localSendNanoTime)

            val localReceiveMillis =
                localTimeAtNano(localReceiveNanoTime)

            /*
             * Standard NTP clock-offset calculation:
             *
             * offset = ((T2 - T1) + (T3 - T4)) / 2
             */
            val offsetMillis = (
                serverReceiveMillis - localSendMillis +
                    (serverTransmitMillis - localReceiveMillis)
                ) / 2L

            val roundTripMillis =
                (localReceiveNanoTime - localSendNanoTime) / 1_000_000L

            return NtpResult(
                offsetMillis = offsetMillis,
                roundTripMillis = roundTripMillis,
                localSendNanoTime = localSendNanoTime,
                localReceiveNanoTime = localReceiveNanoTime
            )
        }
    }

    private fun readNtpTimestamp(
        buffer: ByteBuffer,
        offset: Int
    ): Long {
        val seconds = Integer.toUnsignedLong(buffer.getInt(offset))
        val fraction = Integer.toUnsignedLong(buffer.getInt(offset + 4))

        val unixSeconds =
            seconds - NTP_EPOCH_OFFSET_SECONDS

        val millis =
            fraction * 1_000L / 0x1_0000_0000L

        return unixSeconds * 1_000L + millis
    }

    private fun localTimeAtNano(nanoTime: Long): Long {
        return baseTimeMillis +
            (nanoTime - baseNanoTime) / 1_000_000L
    }

    private data class NtpResult(
        val offsetMillis: Long,
        val roundTripMillis: Long,
        val localSendNanoTime: Long,
        val localReceiveNanoTime: Long
    )

    fun formatTime(milliseconds: Long, decimalSeconds: Boolean = false, hoursInsteadOfDays: Boolean = false): String {
        if (milliseconds <= 0) {
            return "0s"
        }

        val totalSeconds = milliseconds / 1000
        val totalMinutes = totalSeconds / 60
        val totalHours = totalMinutes / 60
        val showTotalHours = hoursInsteadOfDays && totalHours < 24 * 7
        val days = if (showTotalHours) 0 else totalHours / 24
        val hours = if (showTotalHours) totalHours else totalHours % 24
        val minutes = totalMinutes % 60
        val seconds = totalSeconds % 60

        val builder = StringBuilder()

        if (days > 0) {
            builder.append(days).append('d')
        }
        if (hours > 0 || days > 0) {
            if (builder.isNotEmpty()) builder.append(' ')
            builder.append(hours).append('h')
        }
        if (minutes > 0 || (!showTotalHours && (hours > 0 || days > 0))) {
            if (builder.isNotEmpty()) builder.append(' ')
            builder.append(minutes).append('m')
        }
        if (builder.isEmpty()) {
            if (decimalSeconds) {
                val tenths = (milliseconds + 50) / 100
                builder.append(tenths / 10)
                    .append('.')
                    .append(tenths % 10)
                    .append('s')
            } else {
                builder.append(seconds).append('s')
            }
        }

        return builder.toString()
    }

    /**
     * Returns the number of seconds since an epoch timestamp.
     *
     * The timestamp must originate from System.currentTimeMillis() or another
     * Unix epoch source (e.g. Hypixel item NBT timestamp).
     *
     * For nanoTime, use {@link #getSecondsPassedSinceNano(Long)}
     */
    fun getSecondsPassed(timestamp: Long): Long = (TimeUtil.currentTimeMillis() - timestamp) / 1000
}
