// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import java.net.*
import java.util.concurrent.*
import org.aionlink.iccoa.*
import org.aionlink.projection.*
import org.aionlink.wifi.*
import org.junit.Assert.*
import org.junit.Test

class RecoveryTest {
    @Test(timeout = 5000) fun networkLossDuringAuthReacquiresRouteAndIgnoresOldCallbacks() {
        ServerSocket(0, 2, loop).use { server ->
            val routes = LinkedBlockingQueue<Route>()
            val releases = java.util.concurrent.atomic.AtomicInteger()
            val engine = PhoneEngine({
                Route(loop, server.localPort).also {
                    it.onRelease = { releases.incrementAndGet() }
                    routes.add(it)
                }
            }, { grant() }, retries = 1) { fail() }
            val task = FutureTask { engine.run() }
            Thread(task).start()
            try {
                val first = routes.take()
                server.accept().use { first.networkLost() }
                val second = routes.take()
                server.accept().use {
                    first.networkLost()
                    assertFalse(task.isDone)
                    second.networkLost()
                }
                assertEquals(End.LOST, task.get(2, TimeUnit.SECONDS))
                assertEquals(2, releases.get())
            } finally { engine.close() }
        }
    }

    @Test fun encryptedTouchHandlesStreamBoundariesAndTampering() {
        val key = ByteArray(16) { it.toByte() }
        val events = LinkedBlockingQueue<UibcEvent>()
        val stopped = CountDownLatch(1)
        val sample = """{"type":2,"action":1,"keycode":4,"metaState":0}""".toByteArray()
        val server = UibcServer(loop, 0, { events.add(it) }, { if (it == "IO_FAILURE") stopped.countDown() },
            { runCatching { ExperimentalAuthCrypto.sessionOpen(key, it) }.getOrNull() })
        server.use {
            it.start()
            Socket(loop, it.boundPort).use { client ->
                val out = client.getOutputStream()
                val one = ExperimentalAuthCrypto.sessionSeal(key, sample)
                val two = ExperimentalAuthCrypto.sessionSeal(key, sample)
                out.write(one, 0, 3)
                out.write(one.copyOfRange(3, one.size) + two)
                repeat(2) { assertEquals(UibcEvent.Key(1, 4, 0), events.poll(2, TimeUnit.SECONDS)) }
                two[two.lastIndex]++
                out.write(two)
                assertTrue(stopped.await(2, TimeUnit.SECONDS))
                assertTrue(events.isEmpty())
            }
        }
    }

    @Test(timeout = 10000) fun explicitDisconnectAndBadCiphertextAreTerminal() {
        for (bad in listOf(false, true)) ServerSocket(0, 1, loop).use { server ->
            var grants = 0
            val engine = PhoneEngine({ Route(loop, server.localPort) }, { grants++; grant() }) { fail() }
            val task = FutureTask { engine.run() }
            Thread(task).start()
            try {
                server.accept().use { ExperimentalAuthExchangeTest().peer(it, false) }
                Socket(loop, 57219).use {
                    val body = if (bad) ByteArray(21) else ByteArray(0)
                    it.getOutputStream().write(UCarFrameWriter.frame(
                        UCarFrameWriter.flags(0, 1, 0), 1, SessionControlServer.METHOD_DISCONNECT, body, 1, 1))
                    assertEquals(if (bad) End.INVALID else End.DISCONNECTED, task.get(3, TimeUnit.SECONDS))
                    assertEquals(1, grants)
                }
            } finally { engine.close() }
        }
    }

    @Test fun usbCredentialFormatDoesNotRelaxWirelessPolicy() {
        assertThrows(IllegalArgumentException::class.java) {
            ExperimentalNormalAuth("TESTONLY".toByteArray(), byteArrayOf(1), "test", 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExperimentalNormalAuth("INVALID!".toByteArray(), byteArrayOf(1), "test", 1, usb = true)
        }
    }

    @Test(timeout = 5000) fun cancellationAbortsBlockedAuthentication() {
        ServerSocket(0, 1, loop).use { server ->
            val grant = grant()
            val engine = PhoneEngine({ Route(loop, server.localPort) }, { grant }) { fail() }
            val task = FutureTask { engine.run() }
            Thread(task).start()
            server.accept().use {
                engine.close()
                assertEquals(End.CANCELLED, task.get(2, TimeUnit.SECONDS))
                assertTrue(grant.pin.all { it == 0.toByte() })
            }
        }
    }
}
