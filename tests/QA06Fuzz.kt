import org.aionlink.iccoa.*
import org.aionlink.wifi.CarAppMessages
import org.aionlink.wifi.CarConfigSummary
import org.aionlink.projection.UibcParser
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.util.Random

private val random = Random(20261213L)
private fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
private fun expect(condition: Boolean, label: String) { check(condition) { label } }
private inline fun expectedRejection(block: () -> Unit) {
    try { block() } catch (_: IllegalArgumentException) { return } catch (_: EOFException) { return }
}
fun main() {
    val counts = IntArray(5)
    val failures = mutableListOf<String>()
    var failed = 0
    for (i in 0 until 100000) {
        val group = i % 5
        try {
            when (group) {
                0 -> {
                    val flags = random.nextInt(256)
                    val category = random.nextInt(256)
                    val method = random.nextInt(65536)
                    val seq = 1L + random.nextInt(Int.MAX_VALUE - 1)
                    val time = random.nextInt().toLong() and 0xffffffffL
                    val body = bytes(random.nextInt(513))
                    val frame = UCarFrameWriter.frame(flags, category, method, body, seq, time)
                    val stream = ByteArrayInputStream(frame)
                    val f = UCarFrameReader.read(stream, 1024)!!
                    expect(f.header.totalBytes == frame.size && f.header.sequence == seq && f.header.timestampSeconds == time, "UCar header round-trip")
                    expect(f.header.category == category && f.header.method == method && f.bodyCopy().contentEquals(body), "UCar body round-trip")
                    expect(UCarFrameReader.read(stream, 1024) == null, "UCar EOF")
                }
                1 -> {
                    val raw = if (i % 20 == 1) {
                        val h = ByteBuffer.allocate(20).putInt(-1).putInt(1).putInt(0).array()
                        val crc = UCarFrameReader.crc16Arc(h, 18)
                        h[18] = (crc ushr 8).toByte(); h[19] = crc.toByte()
                        h
                    } else bytes(random.nextInt(257))
                    expectedRejection {
                        val f = UCarFrameReader.read(ByteArrayInputStream(raw), 1024)
                        if (f != null) expect(f.header.totalBytes <= raw.size && f.bodyCopy().size <= 1004, "UCar payload bound")
                    }
                }
                2 -> {
                    val mux = UsbMuxDecoder(1024)
                    if (i % 10 == 2) {
                        val channel = 2 + random.nextInt(239)
                        val size = random.nextInt(257)
                        val raw = ByteBuffer.allocate(8 + maxOf(8, size)).putInt(channel).putInt(size).put(bytes(maxOf(8, size))).array()
                        var off = 0
                        val frames = mutableListOf<UsbPacketMetadata>()
                        while (off < raw.size) {
                            val end = minOf(raw.size, off + 1 + random.nextInt(31))
                            frames.addAll(mux.accept(raw.copyOfRange(off, end))); off = end
                        }
                        expect(frames.size == 1 && frames[0].channel == channel && frames[0].declaredBytes == size && !mux.hasPartialFrame, "USB round-trip")
                    } else {
                        expectedRejection { mux.accept(bytes(random.nextInt(257))).forEach { expect(it.declaredBytes in 0..1024, "USB bound") } }
                    }
                }
                3 -> {
                    if (i % 10 == 3) {
                        val id = 1L + random.nextInt(127)
                        val mode = random.nextInt(5).toLong()
                        val raw = UCarFrameWriter.varintField(1, id) + UCarFrameWriter.varintField(3, 3) + UCarFrameWriter.varintField(4, mode)
                        expect(CarAppMessages.appState(raw) != null, "valid app invocation")
                    } else {
                        val raw = bytes(random.nextInt(257))
                        CarAppMessages.appState(raw)?.let { expect(it.size <= 128, "app result bound") }
                        expect(CarConfigSummary.of(raw).length <= 2048, "configuration diagnostic bound")
                    }
                }
                4 -> {
                    val parser = UibcParser()
                    val raw = if (i % 10 == 4) "{\"type\":1,\"action\":0,\"count\":1,\"x0\":1,\"y0\":2}" else bytes(random.nextInt(257)).toString(Charsets.UTF_8)
                    val events = parser.feed(raw)
                    if (i % 10 == 4) expect(events.size == 1, "valid touch")
                    expect(events.size <= raw.length, "UIBC event bound")
                }
            }
            counts[group]++
        } catch (e: Exception) {
            failed++
            if (failures.size < 10) failures.add("case=$i group=$group exception=" + e.javaClass.simpleName)
        }
    }
    println("QA-06 seed=20261213 attempted=100000 passed=" + counts.sum() + " failed=$failed")
    println("QA-06 groups: valid UCar, malformed UCar, USB mux, protobuf, UIBC: " + counts.joinToString())
    failures.forEach(::println)
    check(failed == 0 && counts.all { it == 20000 }) { "QA-06 gate failed; see case indices" }
    println("QA-06 PASS")
}
