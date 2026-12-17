package org.aionlink.projection

import java.io.ByteArrayOutputStream

/**
 * Minimal MPEG-2 TS (ISO/IEC 13818-1) muxer for one H.264 stream and an optional AAC (ADTS) or WFD LPCM stream, carried as
 * RTP payload type 33 (RFC 2250) with up to seven TS packets per datagram, as used by Wi-Fi Display sources.
 * PIDs follow the Wi-Fi Display convention: PMT 0x100, video/PCR 0x1011, audio 0x1100.
 * Thread-safe: video and audio producers may call from different threads.
 */
class TsRtpStreamer(
    private val sendDatagram: (ByteArray) -> Unit,
    ssrc: Int = java.security.SecureRandom().nextInt(),
    private val audio: Boolean = false,
    private val lpcm: Boolean = false
) {
    init { require(!audio || !lpcm) { "Only one negotiated audio codec is supported" } }
    companion object {
        const val TS_SIZE = 188
        const val PMT_PID = 0x100
        const val VIDEO_PID = 0x1011
        const val AUDIO_PID = 0x1100
        const val TS_PER_RTP = 7
        private const val PTS_DELAY_90K = 9000L // 100 ms between PCR and PTS for the sink's buffer.
        private const val RTP_HEADER = 12
        private const val PES_HEADER = 14
        private const val PCR_FIELD = 7

        // MSB-first CRC-32/MPEG-2 (polynomial 0x04C11DB7), one table lookup per byte.
        private val CRC32_TABLE = IntArray(256) { n ->
            var crc = n shl 24
            repeat(8) { crc = if (crc and Int.MIN_VALUE != 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            crc
        }

        fun crc32Mpeg(data: ByteArray, from: Int, to: Int): Int {
            var crc = -1
            for (i in from until to) crc = (crc shl 8) xor CRC32_TABLE[((crc ushr 24) xor data[i].toInt()) and 255]
            return crc
        }

        /** RTP over TCP unicast as read by the ANetworkSession datagram mode: 16-bit big-endian length, then the packet. */
        fun tcpFrame(datagram: ByteArray): ByteArray {
            require(datagram.size <= 0xFFFF)
            val framed = ByteArray(datagram.size + 2)
            framed[0] = (datagram.size ushr 8).toByte(); framed[1] = datagram.size.toByte()
            System.arraycopy(datagram, 0, framed, 2, datagram.size)
            return framed
        }

        /** 7-byte ADTS header (no CRC) for AAC-LC; sampling index 3 = 48 kHz. */
        fun adtsHeader(payloadBytes: Int, samplingIndex: Int = 3, channels: Int = 2): ByteArray {
            val length = payloadBytes + 7
            require(length < 8192)
            return byteArrayOf(0xFF.toByte(), 0xF1.toByte(),
                ((1 shl 6) or (samplingIndex shl 2) or (channels ushr 2)).toByte(),
                (((channels and 3) shl 6) or (length ushr 11)).toByte(),
                ((length ushr 3) and 0xFF).toByte(), (((length and 7) shl 5) or 0x1F).toByte(), 0xFC.toByte())
        }
    }

    private val continuity = IntArray(0x2000)
    private val ssrcValue = ssrc
    private var rtpSequence = java.security.SecureRandom().nextInt(65536)
    // TS packets are written straight into the next RTP datagram: no per-packet or per-PES copies.
    private var datagram = ByteArray(RTP_HEADER + TS_PER_RTP * TS_SIZE)
    private var pendingCount = 0
    private var lastRtpTimestamp = 0L
    private var frames = 0L
    private val pesHeader = ByteArray(PES_HEADER)
    private var patSection: ByteArray? = null
    private var pmtSection: ByteArray? = null
    var datagramsSent = 0L; private set
    var accessUnits = 0L; private set
    var audioFrames = 0L; private set

    /** [annexB] holds a complete access unit with start codes; SPS/PPS must precede keyframes. */
    @Synchronized fun onAccessUnit(annexB: ByteArray, ptsUs: Long, keyframe: Boolean) {
        lastRtpTimestamp = ptsUs * 90 / 1000
        if (keyframe || frames % 30 == 0L) { section(0, patSection ?: pat().also { patSection = it }); section(PMT_PID, pmtSection ?: pmt().also { pmtSection = it }) }
        frames++
        writePes(VIDEO_PID, 0xE0, annexB, ptsUs * 90 / 1000 + PTS_DELAY_90K, ptsUs * 90 / 1000, keyframe, bounded = false)
        flush()
        accessUnits++
    }

    /** [adtsFrame] is one AAC frame including its ADTS header; ignored when the stream was created without audio. */
    @Synchronized fun onAudioFrame(adtsFrame: ByteArray, ptsUs: Long) {
        if (!audio || frames == 0L) return // PSI is emitted with the first video frame.
        writePes(AUDIO_PID, 0xC0, adtsFrame, ptsUs * 90 / 1000 + PTS_DELAY_90K, null, keyframe = false, bounded = true)
        flush()
        audioFrames++
    }

    // Wi-Fi Display LPCM, 6 audio units of 80 stereo frames per private_stream_1 PES.
    private val pcmPacket = ByteArray(4 + 480 * 4).apply {
        this[0] = 0xa0.toByte()
        this[1] = 6
        this[3] = 0x11
    }
    private var pcmOffset = 4
    private var pcmTimestamp = 0L

    /** Complete interleaved stereo frames. A partial 10 ms packet carries over to the next call. */
    @Synchronized fun onPcm16Le(samples: ByteArray, ptsUs: Long) {
        check(lpcm)
        require(samples.size % 4 == 0 && ptsUs >= 0)
        if (frames == 0L) return
        var pos = 0
        while (pos < samples.size) {
            if (pcmOffset == 4) pcmTimestamp = ptsUs + (pos / 4) * 1_000_000L / 48000
            val end = pos + minOf(samples.size - pos, pcmPacket.size - pcmOffset)
            while (pos < end) {
                pcmPacket[pcmOffset++] = samples[pos + 1]
                pcmPacket[pcmOffset++] = samples[pos]
                pos += 2
            }
            if (pcmOffset == pcmPacket.size) {
                pcmOffset = 4
                writePes(AUDIO_PID, 0xbd, pcmPacket, pcmTimestamp * 90 / 1000 + PTS_DELAY_90K,
                    null, keyframe = false, bounded = true)
                flush()
                audioFrames++
            }
        }
    }

    private fun pat(): ByteArray = psi(0x00, 0x0001, byteArrayOf(0x00, 0x01, (0xE0 or (PMT_PID ushr 8)).toByte(), PMT_PID.toByte()))

    private fun pmt(): ByteArray {
        val streams = ByteArrayOutputStream()
        streams.write(byteArrayOf((0xE0 or (VIDEO_PID ushr 8)).toByte(), VIDEO_PID.toByte(), 0xF0.toByte(), 0x00)) // PCR PID
        streams.write(byteArrayOf(0x1B, (0xE0 or (VIDEO_PID ushr 8)).toByte(), VIDEO_PID.toByte(), 0xF0.toByte(), 0x00)) // H.264
        if (audio) streams.write(byteArrayOf(0x0F, (0xE0 or (AUDIO_PID ushr 8)).toByte(), AUDIO_PID.toByte(), 0xF0.toByte(), 0x00)) // AAC ADTS
        if (lpcm) streams.write(byteArrayOf(0x83.toByte(), (0xe0 or (AUDIO_PID ushr 8)).toByte(),
            AUDIO_PID.toByte(), 0xf0.toByte(), 4, 0x83.toByte(), 2, 0x46, 0x2f))
        return psi(0x02, 0x0001, streams.toByteArray())
    }

    /** Long-form PSI section with CRC; [id] is transport_stream_id or program_number. */
    private fun psi(tableId: Int, id: Int, payload: ByteArray): ByteArray {
        val length = 5 + payload.size + 4
        val out = ByteArray(3 + length)
        out[0] = tableId.toByte(); out[1] = (0xB0 or (length ushr 8)).toByte(); out[2] = length.toByte()
        out[3] = (id ushr 8).toByte(); out[4] = id.toByte(); out[5] = 0xC1.toByte(); out[6] = 0; out[7] = 0
        System.arraycopy(payload, 0, out, 8, payload.size)
        val crc = crc32Mpeg(out, 0, out.size - 4)
        for (i in 0..3) out[out.size - 4 + i] = (crc ushr (24 - 8 * i)).toByte()
        return out
    }

    /** Writes one PSI packet; [table] is a complete section and fits in a single TS packet. */
    private fun section(pid: Int, table: ByteArray) {
        val packet = datagram
        val at = RTP_HEADER + pendingCount * TS_SIZE
        header(packet, at, pid, start = true, adaptation = false)
        packet[at + 4] = 0 // pointer_field
        System.arraycopy(table, 0, packet, at + 5, table.size)
        packet.fill(0xFF.toByte(), at + 5 + table.size, at + TS_SIZE)
        packetWritten()
    }

    private fun header(packet: ByteArray, at: Int, pid: Int, start: Boolean, adaptation: Boolean) {
        packet[at] = 0x47
        packet[at + 1] = ((if (start) 0x40 else 0) or (pid ushr 8)).toByte()
        packet[at + 2] = pid.toByte()
        packet[at + 3] = ((if (adaptation) 0x30 else 0x10) or continuity[pid]).toByte()
        continuity[pid] = (continuity[pid] + 1) and 0x0F
    }

    /** Packetizes a PES made of the 14-byte header and [es] without assembling them in a temporary buffer. */
    private fun writePes(pid: Int, streamId: Int, es: ByteArray, pts90: Long, pcr90: Long?, keyframe: Boolean, bounded: Boolean) {
        // PES_packet_length may be 0 (unbounded) only for video; audio PES carry their real length.
        val length = if (bounded) 8 + es.size else 0
        require(length <= 0xFFFF)
        val head = pesHeader
        head[0] = 0; head[1] = 0; head[2] = 1; head[3] = streamId.toByte()
        head[4] = (length ushr 8).toByte(); head[5] = length.toByte()
        head[6] = 0x80.toByte(); head[7] = 0x80.toByte(); head[8] = 5
        timestamp(head, 9, 0x2, pts90)
        val total = PES_HEADER + es.size
        var offset = 0
        var first = true
        while (offset < total) {
            val packet = datagram
            val at = RTP_HEADER + pendingCount * TS_SIZE
            // Adaptation field size including its length byte, and its content bytes before stuffing.
            val pcr = first && pcr90 != null
            var fieldBytes = if (pcr) 1 + PCR_FIELD else 0
            val remaining = total - offset
            val room = TS_SIZE - 4 - fieldBytes
            val stuffing = if (remaining < room) room - remaining else 0
            fieldBytes += stuffing
            header(packet, at, pid, first, fieldBytes > 0)
            var position = at + 4
            if (fieldBytes > 0) {
                packet[position++] = (fieldBytes - 1).toByte()
                var fill = stuffing
                if (pcr) {
                    // adaptation flags: random_access (keyframes) + PCR; PCR base in 90 kHz, extension 0.
                    val base = pcr90!! and 0x1FFFFFFFFL
                    packet[position++] = (if (keyframe) 0x50 else 0x10).toByte()
                    packet[position++] = (base ushr 25).toByte(); packet[position++] = (base ushr 17).toByte()
                    packet[position++] = (base ushr 9).toByte(); packet[position++] = (base ushr 1).toByte()
                    packet[position++] = (((base and 1) shl 7) or 0x7E).toInt().toByte(); packet[position++] = 0
                } else if (stuffing >= 2) {
                    packet[position++] = 0x00 // adaptation flags, then stuffing bytes.
                    fill = stuffing - 2
                } else fill = 0
                packet.fill(0xFF.toByte(), position, position + fill)
                position += fill
            }
            val end = at + TS_SIZE
            // Copy the part of the PES header still pending, then the elementary stream bytes.
            if (offset < PES_HEADER) {
                val n = minOf(PES_HEADER - offset, end - position)
                System.arraycopy(head, offset, packet, position, n)
                position += n; offset += n
            }
            val n = end - position
            if (n > 0) {
                System.arraycopy(es, offset - PES_HEADER, packet, position, n)
                offset += n
            }
            first = false
            packetWritten()
        }
    }

    private fun timestamp(out: ByteArray, at: Int, prefix: Int, value: Long) {
        val v = value and 0x1FFFFFFFFL
        out[at] = ((prefix shl 4) or (((v ushr 30) and 7).toInt() shl 1) or 1).toByte()
        out[at + 1] = (v ushr 22).toByte()
        out[at + 2] = ((((v ushr 15) and 0x7F).toInt() shl 1) or 1).toByte()
        out[at + 3] = (v ushr 7).toByte()
        out[at + 4] = (((v and 0x7F).toInt() shl 1) or 1).toByte()
    }

    private fun packetWritten() {
        if (++pendingCount == TS_PER_RTP) flush()
    }

    private fun flush() {
        if (pendingCount == 0) return
        val size = RTP_HEADER + pendingCount * TS_SIZE
        // A full datagram is handed over as is and replaced; a partial one is trimmed to its exact size.
        val rtp = if (pendingCount == TS_PER_RTP) datagram.also { datagram = ByteArray(it.size) } else datagram.copyOf(size)
        rtp[0] = 0x80.toByte(); rtp[1] = 33
        rtp[2] = (rtpSequence ushr 8).toByte(); rtp[3] = rtpSequence.toByte()
        val ts = lastRtpTimestamp
        for (i in 0..3) rtp[4 + i] = (ts ushr (24 - 8 * i)).toByte()
        for (i in 0..3) rtp[8 + i] = (ssrcValue ushr (24 - 8 * i)).toByte()
        rtpSequence = (rtpSequence + 1) and 0xFFFF
        pendingCount = 0
        sendDatagram(rtp)
        datagramsSent++
    }
}
