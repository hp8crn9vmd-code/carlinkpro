// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.io.IOException
import java.net.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import org.aionlink.iccoa.*
import org.aionlink.projection.*
import org.aionlink.wifi.*

enum class CastOffer(internal val mask: Int) {
    DEFAULT(ExperimentalAuthWire.CLIENT_WORK_MODES),
    NORMAL(1),
    NORMAL_AND_MIRROR(ExperimentalAuthWire.OBSERVED_CLIENT_WORK_MODES)
}

data class SessionOptions(
    val offer: CastOffer = CastOffer.DEFAULT,
    val video: WfdFormats.Preference = WfdFormats.Preference.DEFAULT,
    val authTimeoutMillis: Long = 15000,
    val playTimeoutMillis: Long = 35000
) {
    init { require(authTimeoutMillis in 100..120000 && playTimeoutMillis in 100..120000) }
}

/** Transfers ownership of both arrays. Supply a fresh, explicitly authorized grant per attempt. */
class Grant(val pin: ByteArray, val clientId: ByteArray, val model: String) : AutoCloseable {
    internal var offer = CastOffer.DEFAULT
    internal var binding: Binding? = null
    internal fun auth(usb: Boolean) = ExperimentalNormalAuth(pin, clientId, model,
        offer.mask, usb, binding)
    override fun close() { pin.fill(0); clientId.fill(0) }
}

open class Route(val peer: Inet4Address, val port: Int = 57209, val bind: (Socket) -> Unit = {}) : AutoCloseable {
    init { require(port in 1..65535 && !peer.isAnyLocalAddress && !peer.isMulticastAddress) }
    private val unavailable = CompletableFuture<Unit>()
    private val closed = AtomicBoolean()
    internal var onRelease: () -> Unit = {}
    internal fun networkLost() { unavailable.complete(Unit) }
    internal open fun prepare(lost: (End) -> Unit) {
        unavailable.thenRun { if (!closed.get()) lost(End.LOST) }
    }
    internal open fun localPort(port: Int) = port
    internal open fun bound(port: Int, actual: Int) {}
    internal open fun authenticate(socket: Socket, grant: Grant, listen: (Inet4Address, ByteArray) -> Unit,
                                   sent: () -> Unit): End? {
        var confirmed = false
        val result = ExperimentalAuthExchange.run(socket, peer, port, grant.pin, grant.clientId, grant.model,
            onAuthenticated = listen, attemptFactory = { grant.auth(false) }, confirmed = { confirmed = true; sent() }, bind = bind)
        return when {
            confirmed -> null
            result.startsWith("RESPONSE_") -> End.REJECTED
            result == "TIMEOUT" -> End.TIMEOUT
            result in setOf("TRUNCATED_OR_CLOSED", "IO_FAILURE", "BIND_FAILED") -> End.LOST
            result == "INVALID_FRAME_OR_INPUT" -> End.INVALID
            else -> End.LOCAL_ERROR
        }
    }
    internal open fun configure(source: WfdSource) {}
    override fun close() { if (closed.compareAndSet(false, true)) onRelease() }
}

enum class End { CANCELLED, DENIED, REJECTED, PAIR_AGAIN_REQUIRED, APPROVAL_REQUIRED, INVALID, DISCONNECTED, LOST, TIMEOUT, LOCAL_ERROR }
enum class Phase { CONNECTING, CONFIRMED_SENT, CONTROL, PLAYING }

/** Encoded input only. Calls block on transport backpressure. Discard after the session ends. */
class Stream internal constructor(val mode: WfdVideoMode, val aac: Boolean, val lpcm: Boolean,
                                  private val mux: TsRtpStreamer, private val active: () -> Boolean) {
    val isActive: Boolean get() = active()
    fun video(annexB: ByteArray, ptsUs: Long, keyframe: Boolean) {
        check(active())
        mux.onAccessUnit(annexB, ptsUs, keyframe)
    }
    fun pcm16Le(samples: ByteArray, ptsUs: Long) {
        check(active() && lpcm)
        mux.onPcm16Le(samples, ptsUs)
    }
    fun audio(adts: ByteArray, ptsUs: Long) {
        check(active() && aac)
        mux.onAudioFrame(adts, ptsUs)
    }
}

/** Single use. Call run on a worker thread. Callbacks may run on different I/O threads. */
class PhoneEngine(
    private val route: () -> Route,
    private val authorize: (Route) -> Grant?,
    private val retries: Int = 2,
    private val onPhase: (Phase) -> Unit = {},
    private val onTouch: (UibcEvent) -> Unit = {},
    private val onIdr: () -> Unit = {},
    private val options: SessionOptions = SessionOptions(),
    private val onStream: (Stream) -> Unit
) : AutoCloseable {
    private val started = AtomicBoolean()
    private val cancelled = CountDownLatch(1)
    @Volatile private var current: Attempt? = null
    init { require(retries in 0..8) }

    override fun close() {
        cancelled.countDown()
        current?.cancel()
    }

    fun run(): End {
        check(started.compareAndSet(false, true))
        for (index in 0..retries) {
            if (cancelled.count == 0L) return End.CANCELLED
            val attempt = Attempt()
            current = attempt
            val result = try {
                if (cancelled.count == 0L) return End.CANCELLED
                attempt.connect()
            } catch (_: SecurityException) { End.DENIED }
            catch (_: IOException) { End.LOST }
            catch (_: InterruptedException) { Thread.currentThread().interrupt(); return End.CANCELLED }
            catch (_: Exception) { End.LOCAL_ERROR }
            finally { attempt.close(); current = null }
            if (cancelled.count == 0L) return End.CANCELLED
            if (index == retries || result !in setOf(End.TIMEOUT, End.LOST)) return result
            try {
                if (cancelled.await(minOf(8000L, 250L shl index), TimeUnit.MILLISECONDS)) return End.CANCELLED
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return End.CANCELLED
            }
        }
        error("unreachable")
    }

    private inner class Attempt : AutoCloseable {
        private val end = CompletableFuture<End>()
        private val auth = Socket()
        private val resources = ArrayDeque<AutoCloseable>()
        private val playing = CountDownLatch(1)
        private var binding: Binding? = null
        private var confirmed = false
        private var control = false
        private var pending: Stream? = null
        @Volatile private var published = false
        @Volatile private lateinit var link: Route

        fun cancel() {
            finish(End.CANCELLED)
            if (::link.isInitialized && link is UsbRoute) link.close()
        }
        fun finish(reason: End): Boolean {
            if (end.complete(reason)) {
                playing.countDown()
                runCatching { auth.close() }
                return true
            }
            return false
        }
        override fun close() {
            finish(End.CANCELLED)
            val closing = synchronized(resources) { resources.toList() }
            closing.forEach { runCatching { it.close() } }
        }
        private fun <T : AutoCloseable> own(item: T): T = synchronized(resources) {
            if (end.isDone) { item.close(); throw IOException("Session ended") }
            resources.addFirst(item)
            item
        }
        fun connect(): End {
            onPhase(Phase.CONNECTING)
            if (end.isDone) return end.get()
            link = own(route())
            if (end.isDone) return end.get()
            val result = (authorize(link) ?: return End.DENIED).use { grant ->
                grant.offer = options.offer
                binding = grant.binding
                if (binding?.claim(link, grant.clientId) == false) return End.DENIED
                // Bound the whole exchange, including a peer trickling bytes under SO_TIMEOUT.
                val watchdog = java.util.Timer("CarLinkPro-auth-deadline", true)
                val timeout = object : java.util.TimerTask() {
                    override fun run() {
                        if (finish(End.TIMEOUT) && link is UsbRoute) link.close()
                    }
                }
                watchdog.schedule(timeout, options.authTimeoutMillis)
                try {
                    link.prepare { finish(it) }
                    if (end.isDone) return end.get()
                    link.authenticate(auth, grant, { local, key ->
                        try { listen(local, key) } finally { key.fill(0) }
                    }, { watchdog.cancel(); advance(sent = true) })
                } finally { watchdog.cancel() }
            }
            // A final AUTH frame and transport EOF may be delivered concurrently.
            // Never turn a validated denial or malformed reply into an automatic retry.
            if (result != null && result != End.LOST && result != End.TIMEOUT) return result
            if (end.isDone) return end.get()
            if (result != null) return result
            if (!playing.await(options.playTimeoutMillis, TimeUnit.MILLISECONDS)) finish(End.TIMEOUT)
            return end.get()
        }

        @Synchronized private fun advance(sent: Boolean = false, connected: Boolean = false, stream: Stream? = null) {
            if (end.isDone) return
            try {
                if (sent) { confirmed = true; onPhase(Phase.CONFIRMED_SENT) }
                if (connected) control = true
                if (stream != null) pending = stream
                if (!confirmed || !control || published) return
                if (!announced) { announced = true; onPhase(Phase.CONTROL) }
                val output = pending ?: return
                binding?.accept()
                published = true
                playing.countDown()
                onPhase(Phase.PLAYING)
                onStream(output)
            } catch (_: Exception) { finish(End.LOCAL_ERROR) }
        }
        private var announced = false

        private fun listen(local: Inet4Address, key: ByteArray) {
            val touchKey = key.copyOf()
            own(AutoCloseable { touchKey.fill(0) })
            for (port in listOf(SessionControlServer.MEDIA_PORT, SessionControlServer.SENSOR_PORT, SessionControlServer.PORT)) {
                val active = port == SessionControlServer.PORT
                val server = own(SessionControlServer(local, key.copyOf(), link.localPort(port), active, onFrame = {
                    if (active && it.category == UCarFrameWriter.CATEGORY_CONTROL) when (it.method) {
                        SessionControlServer.METHOD_DISCONNECT -> finish(End.DISCONNECTED)
                        SessionControlServer.METHOD_CAR_TO_FOREGROUND -> onIdr()
                    }
                }, onStatus = {
                    if (active) when (it.stage) {
                        "CONNECTED" -> advance(connected = true)
                        "CLOSED" -> finish(End.LOST)
                        "INVALID_FRAME" -> finish(End.INVALID)
                        "NO_CONNECTION_30S" -> finish(End.TIMEOUT)
                        in SessionControlServer.LOST_STAGES -> finish(End.LOST)
                    }
                }))
                server.expectedPeer = link.peer
                server.start()
                link.bound(port, server.boundPort)
            }
            val touch = own(UibcServer(local, link.localPort(UibcServer.PORT), onEvent = {
                if (published && !end.isDone) onTouch(it)
            }, onStatus = {}, decrypt = { runCatching { ExperimentalAuthCrypto.sessionOpen(touchKey, it) }.getOrNull() }))
            touch.expectedPeer = link.peer
            touch.start()
            link.bound(UibcServer.PORT, touch.boundPort)
            val source = own(WfdSource(local, link.localPort(WfdSource.RTSP_PORT), onStatus = {}, onPlay = { play ->
                try { startMedia(local, play) } catch (_: Exception) { finish(End.LOST) }
            }, onIdrRequest = onIdr, onStop = {
                finish(if (it == "TEARDOWN") End.DISCONNECTED else End.LOST)
            }))
            source.preference = options.video
            source.expectedPeer = link.peer
            link.configure(source)
            source.start()
            link.bound(WfdSource.RTSP_PORT, source.boundPort)
        }

        private fun startMedia(local: Inet4Address, play: WfdPlay) {
            val tcp = play.rtpTcp
            if (link is UsbRoute && tcp == null) throw IOException("USB requires TCP RTP")
            val udp = if (tcp == null) own(DatagramSocket(null)).apply {
                bind(InetSocketAddress(local, WfdSource.RTP_SERVER_PORT))
                connect(play.sink, play.rtpPort)
            } else null
            val aac = play.audioCodec == WfdFormats.AAC_48K_STEREO
            val lpcm = play.audioCodec == WfdFormats.LPCM_48K_STEREO
            val mux = TsRtpStreamer({ packet ->
                try {
                    if (tcp != null) tcp.getOutputStream().write(TsRtpStreamer.tcpFrame(packet))
                    else udp!!.send(DatagramPacket(packet, packet.size, play.sink, play.rtpPort))
                } catch (e: IOException) { finish(End.LOST); throw e }
            }, audio = aac, lpcm = lpcm)
            advance(stream = Stream(play.mode, aac, lpcm, mux) { !end.isDone })
        }
    }
}
