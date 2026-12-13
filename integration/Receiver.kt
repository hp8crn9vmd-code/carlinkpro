// SPDX-License-Identifier: GPL-3.0-or-later
import carlinkpro.*
import java.io.File
import java.security.*
import javax.crypto.SecretKey
import java.util.concurrent.TimeUnit
import org.aionlink.projection.TsRtpStreamer
import kotlin.math.ceil

private fun session(binary: String, dir: File, mode: Authorization, store: TrustedDevices, pair: KeyPair, offer: CastOffer = CastOffer.DEFAULT): Double {
        val process = ProcessBuilder(binary, mode.name, offer.name).also { it.environment().remove("FIXTURE_PASSWORD") }.directory(dir).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val usb = UsbRoute(process.inputStream, process.outputStream)
            val start = System.nanoTime()
            var elapsed = 0L
            val engine = PhoneEngine({ usb }, { route ->
                store.authorize("emulator", route) { request ->
                    check(request.authorization == mode)
                    Provision(pair, "test-only".toByteArray(), "test-phone",
                        if (mode == Authorization.PAIR) "TESTONLY".toByteArray() else null,
                        System.currentTimeMillis() + 30_000)
                }
            }, retries = 0, options = SessionOptions(offer,
                org.aionlink.projection.WfdFormats.Preference.FULL_HD.takeIf { offer == CastOffer.NORMAL }
                    ?: org.aionlink.projection.WfdFormats.Preference.DEFAULT)) { stream ->
                elapsed = System.nanoTime() - start
                check(stream.aac == (offer != CastOffer.NORMAL_AND_MIRROR))
                check(stream.mode.width == if (offer == CastOffer.NORMAL) 1920 else 1280)
                for (i in 0..4) {
                    stream.video(byteArrayOf(0,0,0,1,0x65) + ByteArray(4096), i * 33333L, true)
                    if (stream.aac) stream.audio(TsRtpStreamer.adtsHeader(256) + ByteArray(256), i * 33333L)
                }
            }
            // The receiver exits only after independently checking AUTH, PLAY and media.
            val end = engine.run()
            check(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0 && elapsed > 0) {
                "Receiver did not validate the stream ($end)"
            }
            check(end == End.LOST)
            return elapsed / 1e6
        } finally { process.destroyForcibly().waitFor() }

}

fun main(args: Array<String>) {
    val runs = args[1].toInt().also { require(it in 1..500) }
    fun descriptors() = File("/proc/self/fd").list()!!.size
    fun workers() = Thread.getAllStackTraces().keys.count {
        it.name.startsWith("CarLinkPro-") || it.name.startsWith("AionLink-")
    }
    val dir = File(args[2])
    val password = System.getenv("FIXTURE_PASSWORD").toCharArray()
    val keys = KeyStore.getInstance("PKCS12")
    dir.resolve("fixture.p12").inputStream().use { keys.load(it, password) }
    val key = keys.getKey("record", password) as SecretKey
    val pair = KeyPair(keys.getCertificate("phone").publicKey, keys.getKey("phone", password) as PrivateKey)
    password.fill('\u0000')
    fun runOnce(mode: Authorization, offer: CastOffer = CastOffer.DEFAULT) =
        session(args[0], dir, mode, TrustedDevices(dir.resolve("phone").toPath(), key), pair, offer)
    if (args[3] == "enroll") {
        runOnce(Authorization.PAIR)
        println("Initial enrollment verified")
        return
    }
    runOnce(Authorization.RESUME_USB, CastOffer.NORMAL)
    runOnce(Authorization.RESUME_USB, CastOffer.NORMAL_AND_MIRROR)
    println("Normal cast with 1080p30 and normal/mirror offer with 720p30 video-only passed")
    runOnce(Authorization.RESUME_USB)
    Thread.sleep(250)
    val initial = descriptors()
    val samples = List(runs) { runOnce(Authorization.RESUME_USB) }.sorted()
    Thread.sleep(500)
    val final = descriptors()
    println("$runs trusted receiver sessions passed after warmup. AUTH, PLAY, RTP, TS tables, video PES and ADTS verified.")
    println("Engine start to stream callback, ms: median=${samples[(runs-1)/2]} p95=${samples[ceil(.95*runs).toInt()-1]}")
    println("JVM descriptors $initial -> $final, remaining session workers ${workers()}")
    check(final <= initial + 2 && workers() == 0)
}
