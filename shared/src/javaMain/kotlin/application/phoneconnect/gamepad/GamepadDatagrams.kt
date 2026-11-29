package application.phoneconnect.gamepad

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal const val GAMEPAD_KEY_BYTES = 16
private const val TAG_BYTES = 16
internal const val GAMEPAD_DATAGRAM_BYTES = 2 * Long.SIZE_BYTES + XBOX_REPORT_BYTES + TAG_BYTES
private const val NANOS_PER_MILLI = 1_000_000L
internal const val NANOS_PER_SECOND = 1_000_000_000L
private const val PAUSED_PERIOD_NANOS = 80 * NANOS_PER_MILLI
private const val INPUT_LEASE_NANOS = 500 * NANOS_PER_MILLI
private const val TAP_MILLIS = 24
private const val TAP_FRAMES = (TAP_MILLIS * GAMEPAD_UPDATE_HZ + 999) / 1000
private const val DPAD_BITS = 0x0f

/** Each approved session uses a fresh key and a single sequence of Android-to-Windows datagrams. */
internal class GamepadDatagrams(
    key: ByteArray,
) {
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val secret = SecretKeySpec(key, "AES")
    private var lastSequence = 0L
    private var lastSentMillis = 0L

    fun encode(
        sequence: Long,
        sentMillis: Long,
        report: ByteArray,
    ): ByteArray {
        val payload =
            ByteBuffer
                .allocate(Long.SIZE_BYTES + XBOX_REPORT_BYTES)
                .putLong(sentMillis)
                .put(report)
                .array()
        val packet = ByteBuffer.allocate(GAMEPAD_DATAGRAM_BYTES).putLong(sequence)
        initCipher(Cipher.ENCRYPT_MODE, sequence)
        return packet.put(cipher.doFinal(payload)).array()
    }

    fun decode(
        packet: ByteArray,
        length: Int,
    ): ByteArray? {
        if (length != GAMEPAD_DATAGRAM_BYTES) return null
        val sequence = ByteBuffer.wrap(packet).long
        val plain = decrypt(packet, length, sequence)
        return plain?.let { acceptReport(it, sequence) }
    }

    private fun decrypt(
        packet: ByteArray,
        length: Int,
        sequence: Long,
    ): ByteBuffer? {
        if (sequence <= lastSequence) return null
        initCipher(Cipher.DECRYPT_MODE, sequence)
        return try {
            ByteBuffer.wrap(cipher.doFinal(packet, Long.SIZE_BYTES, length - Long.SIZE_BYTES))
        } catch (_: AEADBadTagException) {
            null
        }
    }

    private fun acceptReport(
        plain: ByteBuffer,
        sequence: Long,
    ): ByteArray? {
        val sentMillis = plain.long
        val report = ByteArray(XBOX_REPORT_BYTES).also { plain.get(it) }
        if (sentMillis < lastSentMillis || !report.isXboxReport()) return null
        lastSequence = sequence
        lastSentMillis = sentMillis
        return report
    }

    private fun initCipher(
        mode: Int,
        sequence: Long,
    ) {
        val nonce =
            ByteBuffer
                .allocate(12)
                .putInt(0)
                .putLong(sequence)
                .array()
        cipher.init(mode, secret, GCMParameterSpec(TAG_BYTES * Byte.SIZE_BITS, nonce))
    }
}

internal fun DatagramSocket.receiveGamepadReports(
    key: ByteArray,
    receiveReport: (ByteArray) -> Unit,
) {
    val reader = GamepadDatagrams(key)
    val buffer = ByteArray(GAMEPAD_DATAGRAM_BYTES + 1)
    val packet = DatagramPacket(buffer, buffer.size)
    // Open the Windows firewall's reply path to this already paired phone and port.
    send(DatagramPacket(byteArrayOf(0), 1))
    while (!isClosed) {
        packet.length = buffer.size
        receive(packet)
        val report = reader.decode(buffer, packet.length) ?: continue
        receiveReport(report)
    }
}

/** Keep recent digital taps across ticks while sending the newest sticks and trigger values. */
internal class GamepadSnapshots {
    private val repeats = IntArray(Short.SIZE_BITS)
    private var direction = 0
    private var directionRepeats = 0
    private var latest = ByteArray(XBOX_REPORT_BYTES)
    private var updatedAt: Long? = null
    private var paused = false

    @Synchronized
    fun update(
        report: ByteArray,
        suspendInput: Boolean,
        now: Long,
    ): Boolean {
        val wasPaused = paused
        paused = suspendInput
        updatedAt = now
        if (paused) {
            repeats.fill(0)
            directionRepeats = 0
            latest = ByteArray(XBOX_REPORT_BYTES)
            return !wasPaused
        }
        val previous = latest.buttons()
        val buttons = report.buttons()
        val pressed = buttons and previous.inv()
        for (bit in DPAD_BIT_COUNT until repeats.size) {
            if (pressed and (1 shl bit) != 0) repeats[bit] = TAP_FRAMES
        }
        val nextDirection = buttons and DPAD_BITS
        if (nextDirection != 0 && nextDirection != (previous and DPAD_BITS)) {
            direction = nextDirection
            directionRepeats = TAP_FRAMES
        }
        latest = report
        return wasPaused
    }

    @Synchronized
    fun take(now: Long): Pair<ByteArray?, Boolean> {
        val updated = updatedAt
        if (updated == null || now - updated >= INPUT_LEASE_NANOS) return null to paused
        var buttons = latest.buttons()
        for (bit in DPAD_BIT_COUNT until repeats.size) {
            if (repeats[bit] == 0) continue
            buttons = buttons or (1 shl bit)
            repeats[bit]--
        }
        if (directionRepeats > 0) {
            if (buttons and DPAD_BITS == 0) buttons = buttons or direction
            directionRepeats--
        }
        return latest.copyOf().also {
            it[0] = buttons.toByte()
            it[1] = (buttons ushr Byte.SIZE_BITS).toByte()
        } to paused
    }

    private fun ByteArray.buttons(): Int =
        (this[0].toInt() and BYTE_MASK) or ((this[1].toInt() and BYTE_MASK) shl Byte.SIZE_BITS)
}

internal class GamepadUdpSender(
    private val socket: DatagramSocket,
    private val key: ByteArray,
) {
    private val snapshots = GamepadSnapshots()
    private val wake = Channel<Unit>(Channel.CONFLATED)

    fun update(
        report: ByteArray,
        suspended: Boolean,
    ) {
        if (snapshots.update(report, suspended, System.nanoTime())) wake.trySend(Unit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun send() {
        val datagrams = GamepadDatagrams(key)
        val started = System.nanoTime()
        var deadline = started
        var previousPeriod = 0L
        var sequence = 0L
        while (currentCoroutineContext().isActive && !socket.isClosed) {
            val now = System.nanoTime()
            val (report, paused) = snapshots.take(now)
            if (report != null) {
                val bytes = datagrams.encode(++sequence, (now - started) / NANOS_PER_MILLI, report)
                socket.send(DatagramPacket(bytes, bytes.size))
            }
            val period = if (paused) PAUSED_PERIOD_NANOS else NANOS_PER_SECOND / GAMEPAD_UPDATE_HZ
            deadline = if (previousPeriod == period) deadline + period else now + period
            previousPeriod = period
            val afterSend = System.nanoTime()
            if (deadline <= afterSend) deadline = afterSend + period
            val waitMillis = (deadline - afterSend + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI
            select {
                wake.onReceive { deadline = System.nanoTime() }
                onTimeout(waitMillis) { }
            }
        }
    }
}

private const val DPAD_BIT_COUNT = 4
private const val BYTE_MASK = 0xff
