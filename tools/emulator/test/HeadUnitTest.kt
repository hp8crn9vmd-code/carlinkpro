import carlinkpro.End
import carlinkpro.Grant
import carlinkpro.PhoneEngine
import carlinkpro.Stream
import carlinkpro.UsbRoute
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.aionlink.projection.TsRtpStreamer
import org.junit.Assert.*
import org.junit.Test

/** Checks the head unit of the emulator tests against the engine itself, without an emulator. */
class HeadUnitTest {
    @Test(timeout = 60_000) fun negotiatesAndCountsMediaOverTwoLinks() {
        val media = Media()
        repeat(2) { link(media, (it + 1) * 40) }
        assertEquals(0, media.errors.get())
        assertEquals(setOf(5, 7, 8), media.nalTypes.toSet())
    }

    private fun link(media: Media, total: Int) {
        val loop = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loop).use { server ->
            val streams = LinkedBlockingQueue<Stream>()
            val touches = CountDownLatch(2)
            val engine = PhoneEngine({
                val socket = Socket(loop, server.localPort)
                UsbRoute(socket.getInputStream(), socket.getOutputStream(), socket)
            }, { Grant("123456".toByteArray(), "exampl".toByteArray(), "test-phone") }, retries = 0,
                onTouch = { touches.countDown() }) { streams.add(it) }
            val run = FutureTask { engine.run() }
            Thread(run).start()
            HeadUnit(server.accept(), media).open().use { unit ->
                val stream = streams.poll(5, TimeUnit.SECONDS)!!
                val key = byteArrayOf(0, 0, 0, 1, 0x67, 1, 0, 0, 0, 1, 0x68, 1, 0, 0, 0, 1, 0x65) + ByteArray(12_000) { 1 }
                repeat(40) {
                    stream.video(key, it * 33_333L, true)
                    stream.audio(TsRtpStreamer.adtsHeader(256) + ByteArray(256), it * 33_333L)
                }
                unit.touch(0, 10, 20)
                unit.touch(1, 10, 20)
                assertTrue(touches.await(5, TimeUnit.SECONDS))
                waitFor("all media", 5000, 20) { media.video.get() == total && media.audio.get() == total }
            }
            assertEquals(End.LOST, run.get(5, TimeUnit.SECONDS))
        }
    }
}
