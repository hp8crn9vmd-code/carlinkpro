// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro.sdk

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.aionlink.projection.TsRtpStreamer

internal fun audioWriter(out: Output): AudioWriter {
    if (out.format.audio == Audio.PCM16_LE) return pcmWriter(out)
    require(out.format.audio == Audio.AAC_ADTS && out.format.sampleRate == 48000)
    val type = MediaFormat.MIMETYPE_AUDIO_AAC
    val format = MediaFormat.createAudioFormat(type, 48000, 2).apply {
        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, 128000)
    }
    val codec = MediaCodec.createEncoderByType(type)
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    } catch (e: Exception) { codec.release(); throw e }
    return object : AudioWriter {
        val info = MediaCodec.BufferInfo()
        override fun write(buffer: ByteArray, size: Int, timestampUs: Long) {
            while (true) {
                val slot = codec.dequeueOutputBuffer(info, 0)
                if (slot < 0) break
                val packet = codec.copyPacket(slot, info)
                if (packet.isNotEmpty() && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0)
                    out.audio(TsRtpStreamer.adtsHeader(packet.size) + packet, info.presentationTimeUs)
            }
            val input = codec.dequeueInputBuffer(10000)
            check(input >= 0)
            checkNotNull(codec.getInputBuffer(input)).apply { clear(); put(buffer, 0, size) }
            codec.queueInputBuffer(input, 0, size, timestampUs, 0)
        }
        override fun close() { codec.release() }
    }
}
