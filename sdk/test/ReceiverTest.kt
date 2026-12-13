// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro.sdk

import android.hardware.usb.UsbAccessory
import carlinkpro.Authorization
import carlinkpro.Provision
import carlinkpro.TrustedDevices
import carlinkpro.UsbRoute
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread
import org.aionlink.projection.TsRtpStreamer
import org.junit.Assert.*
import org.junit.Test

internal fun routes() = Routes({ null })

@Suppress("DEPRECATION")
internal fun accessory(valid: Boolean) =
    UsbAccessory("ICCOA", if (valid) "CarLink" else "unknown", "test", "1.0.0", null, null)

class ReceiverTest {
    private val loop = InetAddress.getByName("127.0.0.1")

    @Test fun deniedDoesNotSendDataOrRetry() {
        ServerSocket(0, 2, loop).use { server ->
            server.soTimeout = 2000
            val session = ProjectionSession(routes().debug(Mode.USB_DEBUGGING, server.localPort), object : Listener {}).start()
            server.accept().use { it.soTimeout = 2000; assertEquals(-1, it.getInputStream().read()) }
            assertTrue(session.awaitClosed(2000))
            assertEquals(Reason.DENIED, session.state.reason)
            assertEquals(1, session.state.attempt)
        }
    }

    @Test(timeout = 90000) fun pairAndResumeThroughBothTunnels() {
        val dir = Files.createTempDirectory("iccoa-sdk").toFile()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val times = mutableListOf<Long>()
        try {
            val modes = listOf(Mode.USB_ONLY, Mode.USB_DEBUGGING, Mode.WIRELESS_DEBUGGING)
            repeat(12) { index ->
                val mode = modes[index % modes.size]
                val auth = if (index == 0) Authorization.PAIR else Authorization.RESUME_USB
                val store = TrustedDevices(dir.resolve("client").toPath(), key)
                val routes = Routes({ route ->
                    store.authorize("receiver", route) { request ->
                        check(request.authorization == auth)
                        Provision(pair, "test-only".toByteArray(), "test-phone",
                            if (auth == Authorization.PAIR) "TESTONLY".toByteArray() else null,
                            System.currentTimeMillis() + 30000)
                    }
                })
                val process = ProcessBuilder(File("build/receiver").absolutePath, auth.name, "DEFAULT")
                    .directory(dir).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                try {
                    ServerSocket(0, 1, loop).use { server ->
                        server.soTimeout = 3000
                        val endpoint = if (mode == Mode.USB_ONLY) routes.endpoint(mode) {
                            UsbRoute(process.inputStream, process.outputStream)
                        } else routes.debug(mode, server.localPort)
                        val active = AtomicReference<Output>()
                        val session = ProjectionSession(endpoint, object : Listener {
                            override fun onStream(output: Output) { active.set(output) }
                        }, 0).start()
                        try {
                            if (mode != Mode.USB_ONLY) {
                                val bridge = server.accept()
                                thread(isDaemon = true) {
                                    runCatching {
                                        val buf = ByteArray(8192)
                                        val src = bridge.getInputStream()
                                        while (true) {
                                            val n = src.read(buf)
                                            if (n < 0) break
                                            process.outputStream.write(buf, 0, n)
                                            process.outputStream.flush()
                                        }
                                    }
                                }
                                thread(isDaemon = true) {
                                    bridge.use { runCatching { process.inputStream.copyTo(it.getOutputStream()) } }
                                }
                            }
                            val deadline = System.nanoTime() + 5_000_000_000L
                            while (active.get() == null && process.isAlive && System.nanoTime() < deadline)
                                Thread.sleep(5)
                            val output = checkNotNull(active.get()) { session.diagnostics().toString() }
                            assertEquals(Audio.AAC_ADTS, output.format.audio)
                            assertEquals(1280, output.format.width)
                            val frame = byteArrayOf(0, 0, 0, 1, 0x65) + ByteArray(4096)
                            val audio = TsRtpStreamer.adtsHeader(256) + ByteArray(256)
                            repeat(5) {
                                output.video(frame, it * 33333L, true)
                                output.audio(audio, it * 33333L)
                            }
                            assertTrue(process.waitFor(4, TimeUnit.SECONDS))
                            assertEquals(0, process.exitValue())
                            assertTrue(session.awaitClosed(2500))
                            assertEquals(Reason.LOST, session.state.reason)
                            assertFalse(output.active)
                            assertEquals(0L, session.diagnostics().callbackErrors)
                            times += session.diagnostics().events.first { it.phase == Phase.PLAYING }.elapsedMs
                        } finally { session.close() }
                    }
                } finally { process.destroyForcibly().waitFor() }
            }
            println("12 C receiver sessions including pairing, direct mux and loopback relays. Start to PLAYING ms: $times")
        } finally { dir.deleteRecursively() }
    }
}
