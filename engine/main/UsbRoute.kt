// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.aionlink.iccoa.*
import org.aionlink.projection.WfdSource

/** A fresh authorized AOA duplex per attempt. Closing must interrupt pending reads and writes. */
class UsbRoute(input: InputStream, private val output: OutputStream,
               private val release: AutoCloseable = AutoCloseable { try { input.close() } finally { output.close() } })
    : Route(InetAddress.getByName("127.0.0.1") as Inet4Address) {
    private val reader = DataInputStream(BufferedInputStream(input, 65536))
    private val closed = AtomicBoolean()
    private val writeLock = Any()
    private val sockets = ConcurrentHashMap<Int, Socket>()
    private val listeners = ConcurrentHashMap<Int, Int>()
    private val allocated = ConcurrentHashMap.newKeySet<Int>()
    private val assigned = ConcurrentHashMap.newKeySet<Int>()
    private val ready = CompletableFuture<Unit>()
    private val response = CompletableFuture<ByteArray>()
    private lateinit var lost: (End) -> Unit
    @Volatile private var announced = false
    private var authChannel = 0
    private var rtpOffered = false
    private val services = mapOf(7236 to 2, 4321 to 2, 57219 to 1, 57229 to 1, 57239 to 1)

    override fun localPort(port: Int) = 0
    override fun bound(port: Int, actual: Int) { listeners[port] = actual }

    private fun send(channel: Int, data: ByteArray) = synchronized(writeLock) {
        if (closed.get()) throw EOFException()
        output.write(ByteBuffer.allocate(8).putInt(channel).putInt(data.size).array())
        output.write(if (data.size < 8) data.copyOf(8) else data)
        output.flush()
    }

    private fun control(port: Int, channel: Int, role: Int, type: Int) =
        send(1, ByteBuffer.allocate(10).putInt(port).putInt(channel).put(role.toByte()).put(type.toByte()).array())

    private fun allocate(): Int = (240 downTo 2).first { allocated.add(it) }

    override fun prepare(lost: (End) -> Unit) {
        this.lost = lost
        for (port in listOf(7236, 4321)) {
            val (header, body) = UsbChannelStartup.request(port)
            output.write(header)
            output.write(body)
        }
        output.flush()
        thread(isDaemon = true, name = "CarLinkPro-USB") {
            try {
                while (!closed.get()) {
                    val channel = reader.readInt()
                    val size = reader.readInt()
                    require(channel in 1..240 && size in 0..1048576)
                    val bytes = ByteArray(maxOf(8, size))
                    reader.readFully(bytes)
                    when (channel) {
                        1 -> { require(size == 10); open(ByteBuffer.wrap(bytes)) }
                        authChannel -> {
                            require(size in 20..20 + ExperimentalAuthWire.MAX_BODY)
                            require(response.complete(bytes))
                        }
                        else -> (sockets[channel] ?: throw IllegalArgumentException("Unknown channel"))
                            .getOutputStream().write(bytes, 0, size)
                    }
                }
            } catch (_: IllegalArgumentException) {
                if (!closed.get()) { lost(End.INVALID); close() }
            } catch (_: IOException) {
                if (!closed.get()) { lost(End.LOST); close() }
            } catch (_: Exception) {
                if (!closed.get()) { lost(End.LOCAL_ERROR); close() }
            }
        }
    }

    private fun open(frame: ByteBuffer) {
        val port = frame.int
        val channel = frame.int
        val role = frame.get().toInt()
        val type = frame.get().toInt()
        when (role) {
            1 -> {
                require(channel == -1)
                when (port) {
                    57209 -> {
                        require(authChannel == 0 && type == 1)
                        authChannel = allocate()
                        control(port, authChannel, 2, type)
                    }
                    15550 -> { require(type == 2 && !rtpOffered); rtpOffered = true }
                    else -> throw IllegalArgumentException("Unsupported service")
                }
                if (authChannel != 0 && rtpOffered) ready.complete(Unit)
            }
            2 -> {
                require(announced && services[port] == type && channel in 2..240)
                require(allocated.add(channel) && assigned.add(port))
                val target = listeners[port] ?: throw IOException("Listener unavailable")
                pump(Socket(peer, target), channel, type == 1)
            }
            3 -> {
                if (channel == authChannel && announced) return
                require(sockets.containsKey(channel))
                sockets[channel]?.close()
            }
            else -> throw IllegalArgumentException("Invalid channel role")
        }
    }

    // Preserve complete UCar records. RAW streams are byte streams, independent of USB reads.
    private fun pump(socket: Socket, channel: Int, ucar: Boolean) {
        sockets[channel] = socket
        if (closed.get()) { socket.close(); throw EOFException() }
        socket.tcpNoDelay = true
        thread(isDaemon = true, name = "CarLinkPro-channel-$channel") {
            try {
                val input = DataInputStream(socket.getInputStream())
                val buffer = ByteArray(16384)
                while (!closed.get()) {
                    if (ucar) {
                        val header = ByteArray(20)
                        input.readFully(header)
                        val bytes = header.copyOf(UCarFrameReader.header(header).totalBytes)
                        input.readFully(bytes, 20, bytes.size - 20)
                        send(channel, bytes)
                    } else {
                        val n = input.read(buffer)
                        if (n < 0) break
                        send(channel, buffer.copyOf(n))
                    }
                }
            } catch (_: IOException) {
                if (!closed.get() && !socket.isClosed) lost(End.LOST)
            } finally { socket.close() }
        }
    }

    override fun configure(source: WfdSource) {
        source.tcpRoute = { port ->
            if (port != 15550 || !rtpOffered || !assigned.add(port)) throw IOException("Unexpected RTP")
            val channel = allocate()
            ServerSocket(0, 1, peer).use { server ->
                val sender = Socket(peer, server.localPort)
                try {
                    val forward = server.accept()
                    if (forward.port != sender.localPort) { forward.close(); throw IOException("Unexpected loopback peer") }
                    control(port, channel, 2, 2)
                    pump(forward, channel, false)
                    sender
                } catch (e: Exception) { sender.close(); throw e }
            }
        }
    }

    override fun authenticate(socket: Socket, grant: Grant, listen: (Inet4Address, ByteArray) -> Unit,
                              sent: () -> Unit): End? {
        try {
            ready.get(5, TimeUnit.SECONDS)
            grant.auth(true).use { auth ->
                val seq = ExperimentalAuthWire.FIRST_SEQUENCE
                val request = auth.request()
                try {
                    send(authChannel, ExperimentalAuthWire.requestFrame(request, seq, System.currentTimeMillis() / 1000))
                } finally { request.proof.fill(0); request.nonce.fill(0); request.clientId.fill(0) }
                val reply = response.get(5, TimeUnit.SECONDS)
                val responseFrame = try { ExperimentalAuthWire.responseFrame(reply, seq) }
                                    finally { reply.fill(0) }
                if (grant.binding?.mode == Authorization.RESUME_USB) {
                    when (responseFrame.result) {
                        1 -> return End.PAIR_AGAIN_REQUIRED
                        2 -> return End.APPROVAL_REQUIRED
                    }
                }
                val check = auth.verify(responseFrame)
                if (check != PeerCheck.VERIFIED_PROOF_AND_SIGNATURE) return End.REJECTED
                listen(peer, auth.sessionKeyCopy())
                val sealed = auth.confirmCipher(peer.hostAddress!!)
                try { send(authChannel, ExperimentalAuthWire.confirmFrame(sealed, seq + 1, System.currentTimeMillis() / 1000)) }
                finally { sealed.fill(0) }
                announced = true
                for (port in listOf(57219, 57229, 57239)) control(port, -1, 1, 1)
                sent()
                return null
            }
        } catch (_: TimeoutException) { return End.TIMEOUT }
        catch (_: IllegalArgumentException) { return End.INVALID }
        catch (_: CancellationException) { return End.LOST }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        ready.cancel(false)
        response.cancel(false)
        sockets.values.forEach { runCatching { it.close() } }
        try { release.close() } catch (_: IOException) { /* detached during shutdown */ }
    }
}
