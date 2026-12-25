// The host-side head unit: the receiver end of the ICCOA USB multiplexer over one TCP link.
import carlinkpro.play
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.aionlink.iccoa.UCarFrameWriter
import org.aionlink.wifi.ExperimentalAuthExchangeTest

/** What arrived over all links: video access units, audio frames, RTP or TS errors and H.264 NAL unit types. */
class Media {
    val video = AtomicInteger()
    val audio = AtomicInteger()
    val errors = AtomicInteger()
    val nalTypes: MutableSet<Int> = ConcurrentHashMap.newKeySet()
}

/** Reads one link's RTP/TS stream. Every link starts at a random RTP sequence number. */
private class Demuxer(private val media: Media) {
    private var tail = ByteArray(0)
    private var sequence = -1

    /** One RTP packet: payload type 33, consecutive sequence numbers and whole 188-byte TS packets. */
    fun rtp(packet: ByteArray) {
        val next = ((packet[2].toInt() and 255) shl 8) or (packet[3].toInt() and 255)
        val whole = packet.size > 12 && (packet.size - 12) % 188 == 0
        if (!whole || packet[1].toInt() and 127 != 33 || (sequence >= 0 && next != (sequence + 1) and 0xffff)) media.errors.incrementAndGet()
        sequence = next
        if (whole) for (at in 12 until packet.size step 188) ts(packet, at)
    }

    private fun ts(b: ByteArray, at: Int) {
        if (b[at].toInt() != 0x47) { media.errors.incrementAndGet(); return }
        val start = b[at + 1].toInt() and 0x40 != 0
        val pid = ((b[at + 1].toInt() and 31) shl 8) or (b[at + 2].toInt() and 255)
        if (start && pid == 0x1100) media.audio.incrementAndGet()
        if (pid != 0x1011) return
        if (start) { media.video.incrementAndGet(); tail = ByteArray(0) }
        val adaptation = (b[at + 3].toInt() shr 4) and 3
        val from = at + 4 + if (adaptation and 2 != 0) 1 + (b[at + 4].toInt() and 255) else 0
        if (adaptation and 1 == 0 || from >= at + 188) return
        // Start codes may straddle two TS packets: keep the last three bytes.
        val data = tail + b.copyOfRange(from, at + 188)
        for (i in 0 until data.size - 3)
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1 && data[i + 3].toInt() and 0x80 == 0)
                media.nalTypes += data[i + 3].toInt() and 31
        tail = data.copyOfRange(maxOf(0, data.size - 3), data.size)
    }
}

/** One connected phone. [open] runs pairing, control and WFD negotiation; media then arrives until the link closes. */
class HeadUnit(private val wire: Socket, media: Media) : Closeable {
    private val demuxer = Demuxer(media)
    private val output = DataOutputStream(wire.getOutputStream().buffered())
    private val channels = ConcurrentHashMap<Int, LinkedBlockingQueue<ByteArray>>()
    @Volatile private var rtpChannel = -1
    @Volatile var closed = false
        private set

    private fun queue(id: Int) = channels.computeIfAbsent(id) { LinkedBlockingQueue() }

    private val reader = Thread({
        try {
            val input = DataInputStream(wire.getInputStream().buffered())
            var pending = ByteArray(0)
            while (true) {
                val channel = input.readInt()
                val size = input.readInt()
                check(channel in 1..240 && size in 0..65536) { "mux record: channel $channel, $size bytes" }
                val data = ByteArray(maxOf(8, size)).also(input::readFully).copyOf(size)
                if (channel == rtpChannel) {
                    pending += data
                    var at = 0
                    while (pending.size - at >= 2) {
                        val length = ((pending[at].toInt() and 255) shl 8) or (pending[at + 1].toInt() and 255)
                        if (pending.size - at - 2 < length) break
                        demuxer.rtp(pending.copyOfRange(at + 2, at + 2 + length))
                        at += 2 + length
                    }
                    pending = pending.copyOfRange(at, pending.size)
                } else if (channel == 1 && ByteBuffer.wrap(data).int == RTP && data[8].toInt() == 2) {
                    rtpChannel = ByteBuffer.wrap(data).getInt(4)
                } else queue(channel).add(data)
            }
        } catch (_: IOException) {
        } finally {
            closed = true
            runCatching { wire.close() }
            channels.values.forEach { it.add(END) }
        }
    }, "headunit-read").apply { isDaemon = true; start() }

    private fun send(channel: Int, data: ByteArray) = synchronized(output) {
        output.writeInt(channel)
        output.writeInt(data.size)
        output.write(if (data.size < 8) data.copyOf(8) else data)
        output.flush()
    }

    private fun announce(port: Int, channel: Int, role: Int, type: Int) =
        send(1, ByteBuffer.allocate(10).putInt(port).putInt(channel).put(role.toByte()).put(type.toByte()).array())

    private fun receive(channel: Int): ByteArray {
        val data = queue(channel).poll(15, TimeUnit.SECONDS) ?: throw IOException("nothing on channel $channel in 15 s")
        if (data === END) { queue(channel).add(END); throw EOFException() }
        return data
    }

    private fun expect(port: Int, role: Int): Int {
        val data = ByteBuffer.wrap(receive(1))
        val actual = data.int
        val channel = data.int
        check(actual == port && data.get().toInt() == role) { "expected service $port, got $actual" }
        return channel
    }

    /** A mux channel as the byte stream the engine tests' receiver side works on. */
    private fun socket(channel: Int) = object : Socket() {
        private val incoming = object : InputStream() {
            var chunk = ByteArrayInputStream(ByteArray(0))
            private fun fill() { while (chunk.available() == 0) chunk = ByteArrayInputStream(receive(channel)) }
            override fun read(): Int { fill(); return chunk.read() }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int { fill(); return chunk.read(bytes, offset, length) }
        }
        override fun getInetAddress(): InetAddress = InetAddress.getByName("127.0.0.1")
        override fun getInputStream(): InputStream = incoming
        override fun getOutputStream() = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(data: ByteArray, off: Int, len: Int) = send(channel, data.copyOfRange(off, off + len))
        }
    }

    fun open(): HeadUnit {
        expect(7236, 1)
        expect(4321, 1)
        announce(57209, -1, 1, 1)
        announce(RTP, -1, 1, 2)
        ExperimentalAuthExchangeTest().peer(socket(expect(57209, 2)), false)
        for (port in listOf(57219, 57229, 57239)) expect(port, 1)
        announce(57219, CONTROL, 2, 1)
        announce(7236, RTSP, 2, 2)
        announce(4321, INPUT, 2, 2)
        announce(57229, 19, 2, 1)
        announce(57239, 41, 2, 1)
        // The phone drops a head unit that stays silent for 20 s: send the protocol's 2 s heartbeat.
        Thread({
            var sequence = 1L
            val flags = UCarFrameWriter.flags(1, UCarFrameWriter.FORMAT_PB3, UCarFrameWriter.TYPE_SEND)
            while (!closed) {
                try {
                    send(CONTROL, UCarFrameWriter.frame(flags, UCarFrameWriter.CATEGORY_CONTROL, 1, ByteArray(0), sequence++,
                        System.currentTimeMillis() / 1000))
                    Thread.sleep(2000)
                } catch (_: IOException) { break }
            }
        }, "headunit-heartbeat").apply { isDaemon = true; start() }
        play(socket(RTSP), RTP, "TCP")
        return this
    }

    /** One finger on a 1280x720 display. Actions: 0 down, 1 up, 2 move. */
    fun touch(action: Int, x: Int, y: Int) = send(INPUT,
        """{"type":1,"action":$action,"width":1280,"height":720,"count":1,"trackID0":0,"x0":$x,"y0":$y}""".toByteArray())

    override fun close() { runCatching { wire.close() }; reader.join(5000) }

    private companion object {
        const val RTP = 15550
        const val CONTROL = 14
        const val RTSP = 27
        const val INPUT = 8
        val END = ByteArray(0)
    }
}
