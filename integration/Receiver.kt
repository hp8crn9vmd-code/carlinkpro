// SPDX-License-Identifier: GPL-3.0-or-later
import carlinkpro.*
import java.io.File
import java.util.concurrent.TimeUnit
import org.aionlink.projection.TsRtpStreamer
import kotlin.math.ceil

private fun session(binary: String): Double {
    val dir = java.nio.file.Files.createTempDirectory("receiver").toFile()
    try {
        val process = ProcessBuilder(binary).directory(dir).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            val usb = UsbRoute(process.inputStream, process.outputStream)
            val start = System.nanoTime()
            var elapsed = 0L
            val engine = PhoneEngine({ usb }, { Grant("TESTONLY".toByteArray(), "test-only".toByteArray(), "test-phone") },
                retries = 0) { stream ->
                elapsed = System.nanoTime() - start
                check(stream.aac)
                for (i in 0..4) {
                    stream.video(byteArrayOf(0,0,0,1,0x65) + ByteArray(4096), i * 33333L, true)
                    stream.audio(TsRtpStreamer.adtsHeader(256) + ByteArray(256), i * 33333L)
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
    } finally { dir.deleteRecursively() }
}

fun main(args: Array<String>) {
    val runs = args[1].toInt().also { require(it in 1..500) }
    fun descriptors() = File("/proc/self/fd").list()!!.size
    fun workers() = Thread.getAllStackTraces().keys.count {
        it.name.startsWith("CarLinkPro-") || it.name.startsWith("AionLink-")
    }
    session(args[0])
    Thread.sleep(250)
    val initial = descriptors()
    val samples = List(runs) { session(args[0]) }.sorted()
    Thread.sleep(500)
    val final = descriptors()
    println("$runs receiver sessions passed after warmup. AUTH, PLAY, RTP, TS tables, video PES and ADTS verified.")
    println("Engine start to stream callback, ms: median=${samples[(runs-1)/2]} p95=${samples[ceil(.95*runs).toInt()-1]}")
    println("JVM descriptors $initial -> $final, remaining session workers ${workers()}")
    check(final <= initial + 2 && workers() == 0)
}
