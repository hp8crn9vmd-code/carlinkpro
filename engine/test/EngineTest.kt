// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.net.*
import java.util.concurrent.*
import org.aionlink.projection.*
import org.aionlink.wifi.*
import org.junit.Assert.*
import org.junit.Test

internal val loop = InetAddress.getByName("127.0.0.1") as Inet4Address
internal fun grant() = Grant("123456".toByteArray(), "test-only".toByteArray(), "test-phone")
internal fun play(sink: Socket, port: Int, transport: String) {
    val reader = WfdSource(loop, onStatus = {}, onPlay = {})
    val input = WfdSourceTest().negotiate(reader, sink, "RTP/AVP/$transport;unicast $port 0 mode=play",
        "wfd_audio_codecs: AAC 00000001 00\r\n")
    fun request(method: String, seq: Int, header: String): WfdSource.Message {
        val data = "$method rtsp://127.0.0.1/wfd1.0/streamid=0 RTSP/1.0\r\nCSeq: $seq\r\n$header\r\n\r\n"
        sink.getOutputStream().write(data.toByteArray())
        return reader.read(input)!!.also { assertEquals(200, it.status) }
    }
    val response = request("SETUP", 2, "Transport: RTP/AVP/$transport;unicast;client_port=$port")
    request("PLAY", 3, "Session: " + response.headers["session"]!!.substringBefore(';'))
}

class EngineTest {
    @Test fun deniedAndInvalidGrantsDoNotRetry() {
        var calls = 0
        val bad = Grant(byteArrayOf(1), byteArrayOf(2), "test")
        for (g in listOf(null, bad)) {
            val engine = PhoneEngine({ Route(loop) }, { calls++; g }) { fail() }
            assertEquals(if (g == null) End.DENIED else End.INVALID, engine.run())
        }
        assertEquals(2, calls)
        assertEquals(0, bad.pin.first().toInt())
        assertEquals(0, bad.clientId.first().toInt())
    }

    @Test(timeout = 15000) fun recoveryAndProjection() {
        val grants = mutableListOf<Grant>()
        val phases = CopyOnWriteArrayList<Phase>()
        val touch = CountDownLatch(1)
        val streams = LinkedBlockingQueue<Stream>()
        ServerSocket(0, 2, loop).use { server ->
            server.soTimeout = 5000
            val engine = PhoneEngine({ Route(loop, server.localPort) },
                { grant().also { grants.add(it) } }, 1, { phases.add(it) }, { touch.countDown() }) { streams.add(it) }
            val task = FutureTask { engine.run() }
            Thread(task).start()
            try {
                repeat(2) { round ->
                    server.accept().use { ExperimentalAuthExchangeTest().peer(it, false) }
                    Socket(loop, 57219).use { control ->
                        control.soTimeout = 3000
                        assertTrue(control.getInputStream().read() >= 0)
                        if (round == 0) return@repeat
                        Socket(loop, 7236).use { sink ->
                            DatagramSocket(0, loop).use { receiver ->
                                receiver.soTimeout = 3000
                                play(sink, receiver.localPort, "UDP")
                                val stream = streams.poll(3, TimeUnit.SECONDS)!!
                                assertTrue(stream.aac)
                                stream.video(byteArrayOf(0,0,0,1,0x65) + ByteArray(4096), 0, true)
                                stream.audio(TsRtpStreamer.adtsHeader(256) + ByteArray(256), 0)
                                val packet = DatagramPacket(ByteArray(1500), 1500)
                                receiver.receive(packet)
                                assertEquals(0x47, packet.data[12].toInt())
                                Socket(loop, 4321).use {
                                    it.getOutputStream().write("""{"type":2,"action":1,"keycode":4,"metaState":0}""".toByteArray())
                                    assertTrue(touch.await(2, TimeUnit.SECONDS))
                                }
                                engine.close()
                                assertEquals(End.CANCELLED, task.get(3, TimeUnit.SECONDS))
                                assertThrows(IllegalStateException::class.java) { stream.video(byteArrayOf(1), 0, false) }
                            }
                        }
                    }
                }
                assertEquals(2, grants.size)
                assertTrue(grants.all { g -> (g.pin + g.clientId).all { it == 0.toByte() } })
                assertEquals(2, phases.count { it == Phase.CONTROL })
                assertEquals(Phase.PLAYING, phases.last())
            } finally { engine.close() }
        }
    }

    @Test(timeout = 6000) fun invalidPeerProofStopsRetries() {
        ServerSocket(0, 1, loop).use { server ->
            var calls = 0
            val engine = PhoneEngine({ Route(loop, server.localPort) }, { calls++; grant() }) { fail() }
            val task = FutureTask { engine.run() }
            Thread(task).start()
            try {
                server.accept().use { ExperimentalAuthExchangeTest().peer(it, true) }
                assertEquals(End.REJECTED, task.get(3, TimeUnit.SECONDS))
                assertEquals(1, calls)
            } finally { engine.close() }
        }
    }
}
