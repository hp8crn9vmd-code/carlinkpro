import carlinkpro.*
import java.io.File
import java.util.concurrent.TimeUnit

fun main(args: Array<String>) {
    val dir = java.nio.file.Files.createTempDirectory("receiver").toFile()
    val process = ProcessBuilder(args[0]).directory(dir).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    try {
        val usb = UsbRoute(process.inputStream, process.outputStream)
        val engine = PhoneEngine({ usb }, { Grant("TESTONLY".toByteArray(), "test-only".toByteArray(), "test-phone") },
            0, { println(it) }) {
            check(it.aac)
            for (i in 0..4) {
                it.video(byteArrayOf(0,0,0,1,0x65) + ByteArray(4096), i * 33333L, true)
                it.audio(org.aionlink.projection.TsRtpStreamer.adtsHeader(256) + ByteArray(256), i * 33333L)
            }
        }
        check(engine.run() == End.LOST) // the emulator exits after validating the media stream
        check(process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0)
        println("Receiver confirmed AUTH, PLAY, RTP, TS tables, video PES and ADTS")
    } finally {
        process.destroyForcibly().waitFor()
        dir.deleteRecursively()
    }
}
