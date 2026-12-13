// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro.sdk

import carlinkpro.grant
import carlinkpro.loop
import carlinkpro.play
import java.net.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.aionlink.wifi.ExperimentalAuthExchangeTest
import org.junit.Assert.*
import org.junit.Test

class WirelessTest {
    private fun authSocket() = ServerSocket().apply {
        reuseAddress = true
        soTimeout = 5000
        bind(InetSocketAddress(loop, 57209))
    }

    @Test(timeout = 30000) fun rejectedProofPlusEofRemainsTerminal() {
        authSocket().use { auth ->
            repeat(20) {
                val attempts = AtomicInteger()
                val endpoint = Routes({ attempts.incrementAndGet(); grant() }).wireless(loop)
                ProjectionSession(endpoint, object : Listener {}).start().use { session ->
                    auth.accept().use { ExperimentalAuthExchangeTest().peer(it, true) }
                    assertTrue(session.awaitClosed(2500))
                    assertEquals(Reason.REJECTED, session.state.reason)
                    assertEquals(1, attempts.get())
                }
            }
        }
    }

    @Test(timeout = 20000) fun controlLossReconnectsAndRoutesVideoAndTouch() {
        val frames = LinkedBlockingQueue<Output>()
        val input = LinkedBlockingQueue<Touch>()
        val listener = object : Listener {
            override fun onStream(output: Output) { frames.offer(output) }
            override fun onTouch(touch: Touch) { input.offer(touch) }
        }
        authSocket().use { auth ->
            val endpoint = Routes({ grant() }).wireless(loop)
            ProjectionSession(endpoint, listener, 1).start().use { session ->
                repeat(2) { round ->
                    auth.accept().use { ExperimentalAuthExchangeTest().peer(it, false) }
                    Socket(loop, 57219).use { control ->
                        control.soTimeout = 3000
                        check(control.getInputStream().read() >= 0)
                        if (round == 0) return@repeat
                        DatagramSocket(0, loop).use { rtp ->
                            Socket(loop, 7236).use { sink ->
                                rtp.soTimeout = 3000
                                play(sink, rtp.localPort, "UDP")
                                val output = checkNotNull(frames.poll(3, TimeUnit.SECONDS))
                                check(output.video(byteArrayOf(0,0,0,1,0x65) + ByteArray(4096), 0, true))
                                val packet = DatagramPacket(ByteArray(1600), 1600)
                                rtp.receive(packet)
                                assertEquals(0x47, packet.data[12].toInt())
                                Socket(loop, 4321).use { client ->
                                    client.getOutputStream().write(
                                        """{"type":1,"action":0,"count":1,"trackID0":3,"x0":245,"y0":96}""".toByteArray())
                                    val touch = checkNotNull(input.poll(3, TimeUnit.SECONDS))
                                    assertEquals(listOf(Point(3, 245, 96)), touch.points)
                                    assertEquals(output.format.width, touch.width)
                                }
                                session.close()
                                assertTrue(session.awaitClosed(3000))
                                assertFalse(output.active)
                                assertEquals(2, session.state.attempt)
                                assertTrue(session.diagnostics().events.any { it.phase == Phase.RETRYING })
                            }
                        }
                    }
                }
            }
        }
    }
}
