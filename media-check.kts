import org.aionlink.projection.TsRtpStreamer

var bytes = 0L
var count = 0
var previous = -1
val mux = TsRtpStreamer({ packet ->
    check(packet.size in 200..1328 && (packet.size - 12) % 188 == 0)
    val sequence = (packet[2].toInt() and 255) * 256 + (packet[3].toInt() and 255)
    if (previous >= 0) check(sequence == (previous + 1) % 65536)
    previous = sequence
    for (i in 12 until packet.size step 188) check(packet[i].toInt() == 0x47)
    bytes += packet.size
    count++
}, 42, true)
val key = byteArrayOf(0,0,0,1,0x65) + ByteArray(32768)
val delta = byteArrayOf(0,0,0,1,0x41) + ByteArray(16384)
val audio = TsRtpStreamer.adtsHeader(256) + ByteArray(256)
val start = System.nanoTime()
repeat(36000) { i ->
    val time = i * 1_000_000L / 30
    val sync = i % 30 == 0
    mux.onAccessUnit(if (sync) key else delta, time, sync)
    mux.onAudioFrame(audio, time)
}
check(count > 65536)
println("$count packets, $bytes bytes in ${(System.nanoTime()-start)/1e9} seconds")
