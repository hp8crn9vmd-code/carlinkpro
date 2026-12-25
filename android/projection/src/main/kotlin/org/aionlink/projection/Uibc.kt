package org.aionlink.projection

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** Events from the receiver's touchscreen/keys, in the video frame's coordinate space. */
sealed class UibcEvent {
    data class Pointer(val id: Int, val x: Int, val y: Int)
    /** [action] uses Android MotionEvent action codes (0 down, 1 up, 2 move, 5/6 pointer down/up). */
    data class Touch(val action: Int, val width: Int, val height: Int, val pointers: List<Pointer>) : UibcEvent()
    /** [action] uses Android KeyEvent actions (0 down, 1 up); [keyCode] uses Android key codes. */
    data class Key(val action: Int, val keyCode: Int, val metaState: Int) : UibcEvent()
}

/**
 * Parser for the receiver's UIBC stream as handled by Samsung (q5/f.java): concatenated flat JSON objects,
 * each ending with '}'. type 1 = touch {action,width,height,count,trackID<i>,x<i>,y<i>}; otherwise a key
 * {action,keycode,metaState}. Independent minimal parser for integer-valued fields only.
 */
class UibcParser {
    private val pending = StringBuilder()
    private val field = Regex("\"(\\w+)\"\\s*:\\s*(-?\\d+)")

    fun feed(chunk: String): List<UibcEvent> {
        pending.append(chunk)
        if (pending.length > 65536) pending.setLength(0)
        val events = mutableListOf<UibcEvent>()
        while (true) {
            val end = pending.indexOf("}")
            if (end < 0) break
            val start = pending.lastIndexOf("{", end)
            val text = if (start >= 0) pending.substring(start, end + 1) else ""
            pending.delete(0, end + 1)
            parse(text)?.let(events::add)
        }
        return events
    }

    fun parse(json: String): UibcEvent? {
        val values = field.findAll(json).associate { it.groupValues[1] to it.groupValues[2].toLongOrNull() }
        fun int(name: String) = values[name]?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()
        val action = int("action") ?: return null
        if (int("type") == 1) {
            val count = int("count")?.takeIf { it in 1..10 } ?: return null
            val pointers = (0 until count).map { i ->
                UibcEvent.Pointer(int("trackID$i") ?: i, int("x$i") ?: return null, int("y$i") ?: return null)
            }
            return UibcEvent.Touch(action, int("width") ?: 0, int("height") ?: 0, pointers)
        }
        return UibcEvent.Key(action, int("keycode") ?: return null, int("metaState") ?: 0)
    }
}

/** Maps a point of the W×H video frame back to the phone screen mirrored into it (scaled to fit, centered). */
object UibcMapper {
    fun map(x: Int, y: Int, videoWidth: Int, videoHeight: Int, screenWidth: Int, screenHeight: Int): Pair<Float, Float>? {
        if (videoWidth <= 0 || videoHeight <= 0 || screenWidth <= 0 || screenHeight <= 0) return null
        val limit = 1 shl 20 // Keeps every product inside Long; far beyond any display.
        if (maxOf(videoWidth, videoHeight, screenWidth, screenHeight) > limit || x !in -limit..limit || y !in -limit..limit) return null
        // Exact rational inverse with integer bounds checks; one correctly rounded division per axis.
        val w = videoWidth.toLong(); val h = videoHeight.toLong(); val sw = screenWidth.toLong(); val sh = screenHeight.toLong()
        val xn: Long; val xd: Long; val yn: Long; val yd: Long
        if (w * sh <= h * sw) { xn = x * sw; xd = w; yn = 2L * y * sw - (h * sw - sh * w); yd = 2 * w }
        else { xn = 2L * x * sh - (w * sh - sw * h); xd = 2 * h; yn = y * sh; yd = h }
        if (xn < 0 || yn < 0 || xn >= sw * xd || yn >= sh * yd) return null
        return (xn.toDouble() / xd).toFloat() to (yn.toDouble() / yd).toFloat()
    }
}

/**
 * Phone-side UIBC listener (Samsung binds TCP 4321 and accepts the receiver). Plain JSON by default; when the
 * receiver encrypts, [decrypt] may unwrap a session envelope. Event content is never exported.
 */
class UibcServer(
    private val local: InetAddress, private val port: Int = PORT,
    private val onEvent: (UibcEvent) -> Unit, private val onStatus: (String) -> Unit,
    private val decrypt: ((ByteArray) -> ByteArray?)? = null
) : AutoCloseable {
    companion object { const val PORT = 4321 }
    @Volatile private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null
    @Volatile private var closed = false
    @Volatile var events = 0; private set

    internal var expectedPeer: InetAddress? = null
    fun start() {
        val listener = ServerSocket()
        server = listener
        listener.reuseAddress = true
        listener.bind(InetSocketAddress(local, port), 1)
        onStatus("LISTENING")
        Thread({ run(listener) }, "AionLink-uibc").apply { isDaemon = true; start() }
    }

    val boundPort: Int get() = server?.localPort ?: -1

    private fun run(listener: ServerSocket) {
        try {
            listener.soTimeout = 60000
            val socket = listener.accept()
            client = socket
            if (closed || (expectedPeer != null && socket.inetAddress != expectedPeer)) {
                socket.close()
                throw IOException("Unexpected peer")
            }
            onStatus("CONNECTED")
            val parser = UibcParser()
            val input = java.io.DataInputStream(java.io.BufferedInputStream(socket.getInputStream()))
            val buffer = ByteArray(3000)
            // TCP reads may split or coalesce GCM envelopes. Select the stream format once.
            input.mark(1)
            val encrypted = input.read() == 0
            input.reset()
            while (!closed) {
                val data = if (encrypted) {
                    val ivSize = input.readInt()
                    if (ivSize !in 12..16) throw IOException("Bad UIBC IV length")
                    val iv = ByteArray(ivSize).also { input.readFully(it) }
                    val size = input.readInt()
                    if (size !in 16..65552) throw IOException("Bad UIBC ciphertext length")
                    val frame = java.nio.ByteBuffer.allocate(8 + ivSize + size)
                        .putInt(ivSize).put(iv).putInt(size).array()
                    input.readFully(frame, 8 + ivSize, size)
                    decrypt?.invoke(frame) ?: throw IOException("Invalid UIBC envelope")
                } else {
                    val count = input.read(buffer)
                    if (count < 0) { onStatus("CLOSED_BY_RECEIVER"); break }
                    buffer.copyOf(count)
                }
                try {
                    parser.feed(String(data, Charsets.UTF_8)).forEach { events++; onEvent(it) }
                } finally { data.fill(0) }
            }
        } catch (_: java.net.SocketTimeoutException) { if (!closed) onStatus("NO_CONNECTION_60S") }
        catch (_: IOException) { if (!closed) onStatus("IO_FAILURE") }
        finally { close() }
    }

    @Synchronized override fun close() {
        if (closed) return
        closed = true
        try { client?.close() } catch (_: IOException) { }
        try { server?.close() } catch (_: IOException) { }
    }
}
