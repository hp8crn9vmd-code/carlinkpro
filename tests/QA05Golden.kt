import org.aionlink.iccoa.*
import org.aionlink.wifi.CarAppMessages
import org.aionlink.wifi.CarConfigSummary
import java.io.ByteArrayInputStream
import java.io.EOFException

private fun hex(s: String) = s.filterNot { it.isWhitespace() }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun same(label: String, actual: ByteArray, expected: String) {
    check(actual.contentEquals(hex(expected))) { label }
}
private inline fun rejected(block: () -> Unit) {
    var rejected = false
    try { block() } catch (_: IllegalArgumentException) { rejected = true }
    check(rejected) { "expected rejection" }
}

fun main() {
    val golden = hex("000000170102030489abcdef0b0301020000092baabbcc")
    val encoded = UCarFrameWriter.frame(11, 3, 258, hex("aabbcc"), 0x01020304, 0x89abcdef)
    check(encoded.contentEquals(golden))
    val h = UCarFrameReader.header(golden.copyOf(20))
    check(h.totalBytes == 23 && h.sequence == 0x01020304L && h.timestampSeconds == 0x89abcdefL)
    check(h.source == 1 && h.format == 1 && h.messageType == 1 && h.category == 3 && h.method == 258 && h.reserved == 0)
    check(UCarFrameReader.crc16Arc("123456789".toByteArray()) == 0xbb3d)
    rejected { UCarFrameReader.header(golden.copyOf(20).also { it[5] = 99 }) }
    rejected { UCarFrameReader.header(golden.copyOf(20), 22) }
    rejected { UCarFrameWriter.frame(0, 1, 1, ByteArray(0), 0, 0) }
    rejected { UCarFrameWriter.frame(0, 1, 1, ByteArray(0), 1, 0x100000000) }
    val input = ByteArrayInputStream(golden.copyOf(22))
    var truncated = false
    try { UCarFrameReader.read(input) } catch (_: EOFException) { truncated = true }
    check(truncated)
    same("varint", UCarFrameWriter.varintField(1, 150), "089601")
    same("large field", UCarFrameWriter.varintField(100, 128), "a0068001")
    same("negative varint", UCarFrameWriter.varintField(1, -1), "08ffffffffffffffffff01")
    same("app list", CarAppMessages.appList(), "0801120e0802120841696f6e4c696e6b1801")
    same("app state", CarAppMessages.appState(hex("080218032001a00601"))!!, "0802100118012003")
    check(CarAppMessages.appState(hex("08021809")) == null)
    check(CarConfigSummary.of(hex("10800a18d005a00601")).contains("pantallaAncho=1280; pantallaAlto=720"))
    val (head, body) = UsbChannelStartup.request(7236)
    same("USB header", head, "000000010000000a")
    same("USB body", body, "00001c44ffffffff0102")
    val mux = UsbMuxDecoder()
    val packets = (head + body).flatMap { mux.accept(byteArrayOf(it)) }
    check(packets.size == 1 && !mux.hasPartialFrame)
    check(packets[0].control!!.knownPort == 7236 && packets[0].control!!.channelId == -1)
    val padded = UsbMuxDecoder().accept(hex("00000002000000000000000000000000"))
    check(padded.single().declaredBytes == 0 && padded.single().channel == 2)
    println("QA-05 CarLink: golden UCar, CRC, proto3, unknown fields and USB mux passed")
    var count = 0
    for (flags in listOf(0, 1, 11, 31, 255)) for (size in listOf(0, 1, 127, 128, 1024, 16384)) {
        for (timestamp in listOf(0L, 0x7fffffffL, 0xffffffffL)) {
            val data = ByteArray(size) { (it * 31 + flags).toByte() }
            val wire = UCarFrameWriter.frame(flags, 250, 65535, data, 0x7fffffff, timestamp)
            val stream = ByteArrayInputStream(wire + wire)
            repeat(2) {
                val f = UCarFrameReader.read(stream)!!
                check(f.header.totalBytes == size + 20 && f.header.timestampSeconds == timestamp)
                check(f.header.sequence == 0x7fffffffL && f.header.unknownFlagBits == (flags and 0xe0))
                check(f.header.category == 250 && f.header.method == 65535 && f.header.authMessageLabel == null)
                check(f.bodyCopy().contentEquals(data))
                if (size > 0) {
                    f.bodyCopy()[0] = 0
                    check(f.bodyCopy().contentEquals(data))
                }
            }
            check(UCarFrameReader.read(stream) == null)
            count++
        }
    }
    println("QA-05 CarLink: $count concatenated round-trip cases passed")
    println("QA-05 PASS")
}
