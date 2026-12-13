// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.util.concurrent.*
import org.aionlink.wifi.ExperimentalAuthExchangeTest
import org.junit.Assert.*
import org.junit.Test

/** Receiver emulator. Each channel is exposed to the existing independent test peer as a byte stream. */
private class Accessory(private val wire: Socket) {
    private val input = DataInputStream(wire.getInputStream())
    private val output = DataOutputStream(wire.getOutputStream())
    private val pending = mutableMapOf<Int, ArrayDeque<ByteArray>>()
    var rtp = 0

    fun detach() = wire.shutdownOutput()

    fun send(id: Int, data: ByteArray) {
        output.writeInt(id)
        output.writeInt(data.size)
        output.write(data.copyOf(maxOf(8, data.size)))
        output.flush()
    }

    fun control(port: Int, channel: Int, role: Int, type: Int) =
        send(1, ByteBuffer.allocate(10).putInt(port).putInt(channel).put(role.toByte()).put(type.toByte()).array())

    fun receive(id: Int): ByteArray {
        while (true) {
            pending[id]?.removeFirstOrNull()?.let { return it }
            val ch = input.readInt()
            val size = input.readInt()
            check(ch in 1..240 && size in 0..65536)
            val data = ByteArray(maxOf(8, size))
            input.readFully(data)
            if (ch == 1 && ByteBuffer.wrap(data).int == 15550) {
                rtp = ByteBuffer.wrap(data).getInt(4)
                continue
            }
            pending.getOrPut(ch) { ArrayDeque() }.add(data.copyOf(size))
        }
    }

    fun expect(port: Int, role: Int, type: Int): Int {
        val data = ByteBuffer.wrap(receive(1))
        assertEquals(port, data.int)
        val id = data.int
        assertEquals(role, data.get().toInt())
        assertEquals(type, data.get().toInt())
        return id
    }

    fun channel(id: Int) = object : Socket() {
        private val incoming = object : InputStream() {
            var chunk = ByteArrayInputStream(ByteArray(0))
            override fun read(): Int {
                if (chunk.available() == 0) chunk = ByteArrayInputStream(receive(id))
                return chunk.read()
            }
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (chunk.available() == 0) chunk = ByteArrayInputStream(receive(id))
                return chunk.read(bytes, offset, length)
            }
        }
        override fun getInetAddress() = loop
        override fun getInputStream(): InputStream = incoming
        override fun getOutputStream() = object : OutputStream() {
            override fun write(b: Int) = error("Expected complete write")
            override fun write(data: ByteArray, off: Int, len: Int) = send(id, data.copyOfRange(off, off + len))
        }
    }
}

class UsbTest {
    private fun fixture(test: (Accessory, BlockingQueue<Stream>, PhoneEngine, Future<End>) -> Unit) {
        ServerSocket(0, 1, loop).use { server ->
            Socket(loop, server.localPort).use { device ->
                server.accept().use { wire ->
                    wire.soTimeout = 4000
                    val streams = LinkedBlockingQueue<Stream>()
                    val engine = PhoneEngine({ UsbRoute(device.getInputStream(), device.getOutputStream(), device) },
                        { grant() }, 0) { streams.add(it) }
                    val task = FutureTask { engine.run() }
                    Thread(task).start()
                    try {
                        val peer = Accessory(wire)
                        assertEquals(-1, peer.expect(7236, 1, 2))
                        assertEquals(-1, peer.expect(4321, 1, 2))
                        test(peer, streams, engine, task)
                    } finally { engine.close(); task.get(3, TimeUnit.SECONDS) }
                }
            }
        }
    }

    @Test(timeout = 15000) fun usbAuthControlPlayAndRtp() = fixture { peer, streams, engine, task ->
        peer.control(57209, -1, 1, 1)
        peer.control(15550, -1, 1, 2)
        val auth = peer.expect(57209, 2, 1)
        assertTrue(auth in 2..240)
        peer.channel(auth).use { ExperimentalAuthExchangeTest().peer(it, false) }
        for (port in listOf(57219, 57229, 57239)) assertEquals(-1, peer.expect(port, 1, 1))
        peer.control(57219, 14, 2, 1)
        peer.control(7236, 27, 2, 2)
        peer.control(4321, 8, 2, 2)
        peer.control(57229, 19, 2, 1)
        peer.control(57239, 41, 2, 1)
        peer.send(8, "{}".toByteArray())
        assertTrue(peer.receive(14).size >= 20)
        peer.channel(27).use { play(it, 15550, "TCP") }
        val stream = streams.poll(3, TimeUnit.SECONDS)!!
        assertTrue(peer.rtp in 2..240 && peer.rtp != auth)
        stream.video(byteArrayOf(0,0,0,1,0x65) + ByteArray(2048), 1000, true)
        peer.channel(peer.rtp).use {
            val input = DataInputStream(it.getInputStream())
            val packet = ByteArray(input.readUnsignedShort())
            input.readFully(packet)
            assertEquals(33, packet[1].toInt() and 127)
            assertEquals(0x47, packet[12].toInt())
        }
        engine.close()
        assertEquals(End.CANCELLED, task.get(2, TimeUnit.SECONDS))
    }

    @Test(timeout = 12000) fun rejectedProofWinsOverImmediateDetach() {
        repeat(8) {
            fixture { peer, streams, _, task ->
                peer.control(57209, -1, 1, 1)
                peer.control(15550, -1, 1, 2)
                val auth = peer.expect(57209, 2, 1)
                peer.channel(auth).use { ExperimentalAuthExchangeTest().peer(it, true) }
                peer.detach()
                assertEquals(End.REJECTED, task.get(3, TimeUnit.SECONDS))
                assertTrue(streams.isEmpty())
            }
        }
    }

    @Test(timeout = 7000) fun noPreAuthForwarding() = fixture { peer, streams, _, task ->
        peer.control(57219, 3, 2, 1)
        assertEquals(End.INVALID, task.get(3, TimeUnit.SECONDS))
        assertTrue(streams.isEmpty())
    }

    @Test(timeout = 7000) fun unsupportedOrDuplicateServicesAreNotRetried() {
        fixture { peer, _, _, task ->
            peer.control(80, -1, 1, 1)
            assertEquals(End.INVALID, task.get(2, TimeUnit.SECONDS))
        }
        fixture { peer, _, _, task ->
            repeat(2) { peer.control(57209, -1, 1, 1) }
            assertEquals(End.INVALID, task.get(2, TimeUnit.SECONDS))
        }
    }

    @Test(timeout = 7000) fun unframedDetachRemainsRecoverable() = fixture { peer, _, _, task ->
        peer.detach()
        assertEquals(End.LOST, task.get(3, TimeUnit.SECONDS))
    }

    @Test(timeout = 7000) fun cancelWhileWaitingForChannels() = fixture { _, _, engine, task ->
        engine.close()
        assertEquals(End.CANCELLED, task.get(2, TimeUnit.SECONDS))
    }
}
