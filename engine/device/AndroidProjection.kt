// SPDX-License-Identifier: GPL-3.0-or-later
package carlinkpro

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.*
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import org.aionlink.projection.*

/**
 * Android 10+ adapter. The caller owns consent and the mediaProjection foreground
 * service. This adapter takes exclusive ownership of the approved projection.
 * Only playback eligible for Android's public capture API is requested.
 */
class AndroidProjection(
    private val projection: MediaProjection,
    private val densityDpi: Int,
    private val capturePlayback: Boolean = false,
    private val onFailure: (Exception) -> Unit
) : AutoCloseable {
    private val stopped = AtomicBoolean()
    private var display: VirtualDisplay? = null
    private var pump: Pump? = null
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { close() }
    }
    private var engine: PhoneEngine? = null

    init {
        require(densityDpi > 0)
        projection.registerCallback(callback, Handler(Looper.getMainLooper()))
    }

    /** Blocking entry point, one invocation per consent. The app dispatches approved input events. */
    fun run(route: () -> Route, authorize: (Route) -> Grant?, retries: Int = 2,
            options: SessionOptions = SessionOptions(), onPhase: (Phase) -> Unit = {},
            onInput: (UibcEvent) -> Unit = {}): End {
        check(Looper.myLooper() != Looper.getMainLooper())
        val session = PhoneEngine(route, authorize, retries, { phase ->
            if (phase == Phase.CONNECTING) detach()
            onPhase(phase)
        }, onInput, { requestKeyframe() }, options) { stream ->
            try { attach(stream) } catch (e: Exception) { onFailure(e); throw e }
        }
        synchronized(this) {
            check(!stopped.get() && engine == null)
            engine = session
        }
        return try { session.run() } finally { close() }
    }

    @Synchronized private fun requestKeyframe() { pump?.idr?.set(true) }

    @Synchronized private fun attach(stream: Stream) {
        check(!stopped.get() && pump == null)
        val next = Pump(stream)
        pump = next
        try {
            val surface = next.setup()
            val mode = stream.mode
            // Android 14+ permits one display creation per authorization.
            val previous = display
            if (previous == null) {
                display = checkNotNull(projection.createVirtualDisplay("CarLinkPro", mode.width, mode.height,
                    densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null))
            } else {
                previous.resize(mode.width, mode.height, densityDpi)
                previous.surface = surface
            }
            next.start()
        } catch (e: Exception) { detach(); throw e }
    }

    @Synchronized private fun detach() {
        val old = pump ?: return
        pump = null
        runCatching { display?.surface = null }
        old.close()
    }

    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        synchronized(this) {
            engine?.close()
            detach()
            runCatching { display?.release() }
            display = null
            runCatching { projection.unregisterCallback(callback) }
            projection.stop()
        }
    }

    private inner class Pump(val stream: Stream) : AutoCloseable {
        val idr = AtomicBoolean()
        private val closing = AtomicBoolean()
        private var video: MediaCodec? = null
        private var audio: MediaCodec? = null
        private var recorder: AudioRecord? = null
        private var surface: Surface? = null
        private var csd = ByteArray(0)
        private var worker: Thread? = null

        fun setup(): Surface {
            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            video = encoder
            try {
                encoder.configure(videoFormat(stream.mode), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            } catch (e: RuntimeException) {
                if (e !is IllegalArgumentException && e !is IllegalStateException) throw e
                // Refused profile and level: use the encoder's own defaults, which for AVC is the baseline profile.
                encoder.reset()
                encoder.configure(videoDefaults(stream.mode), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            val input = encoder.createInputSurface()
            surface = input
            encoder.start()
            if (capturePlayback && (stream.aac || stream.lpcm)) {
                recorder = playbackRecorder(projection)
                if (stream.aac) {
                    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                    audio = codec
                    codec.configure(aacFormat(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    codec.start()
                }
            }
            return input
        }

        fun start() {
            worker = thread(isDaemon = true, name = "CarLinkPro-capture") {
                var failure: Exception? = null
                try { drain() }
                catch (e: Exception) {
                    if (!closing.get() && stream.isActive && !stopped.get()) failure = e
                } finally { release() }
                failure?.let {
                    try { onFailure(it) } finally { this@AndroidProjection.close() }
                }
            }
        }

        private fun drain() {
            val encoder = checkNotNull(video)
            val pcm = ByteArray(1920)
            val info = MediaCodec.BufferInfo()
            var audioOrigin = 0L
            var audioFrames = 0L
            var started = false
            while (!closing.get() && stream.isActive) {
                if (idr.getAndSet(false)) encoder.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                })
                val index = encoder.dequeueOutputBuffer(info, 3000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val fmt = encoder.outputFormat
                    csd = listOf("csd-0", "csd-1").mapNotNull { fmt.getByteBuffer(it)?.duplicate()?.bytes() }
                        .fold(ByteArray(0)) { a, b -> a + b }
                } else if (index >= 0) {
                    val pts = info.presentationTimeUs
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    val data = readOutput(encoder, index, info)
                    if (config) csd = data
                    else if (data.isNotEmpty() && (started || key)) {
                        stream.video(annexB(csd, data, key), pts, key)
                        if (!started) {
                            started = true
                            audioOrigin = pts
                            recorder?.startRecording()
                        }
                    }
                }
                val source = recorder ?: continue
                if (!started) continue
                val codec = audio
                if (codec != null) {
                    while (true) {
                        val out = codec.dequeueOutputBuffer(info, 0)
                        if (out < 0) break
                        val payload = readOutput(codec, out, info)
                        if (payload.isNotEmpty() && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0)
                            stream.audio(TsRtpStreamer.adtsHeader(payload.size) + payload, info.presentationTimeUs)
                    }
                }
                val n = source.read(pcm, 0, pcm.size, AudioRecord.READ_NON_BLOCKING)
                check(n >= 0 && n % 4 == 0) { "Playback capture failed" }
                if (n == 0) continue
                val pts = audioOrigin + audioFrames * 1_000_000 / 48000
                audioFrames += n / 4
                if (codec == null) stream.pcm16Le(pcm.copyOf(n), pts)
                else {
                    val slot = codec.dequeueInputBuffer(10000)
                    check(slot >= 0) { "AAC encoder stalled" }
                    checkNotNull(codec.getInputBuffer(slot)).apply { clear(); put(pcm, 0, n) }
                    codec.queueInputBuffer(slot, 0, n, pts, 0)
                }
            }
        }

        private fun release() {
            runCatching { recorder?.stop() }
            runCatching { recorder?.release() }
            runCatching { audio?.release() }
            runCatching { video?.release() }
            runCatching { surface?.release() }
        }
        override fun close() {
            if (closing.compareAndSet(false, true) && worker == null) release()
        }
    }
}

private fun ByteBuffer.bytes() = ByteArray(remaining()).also { get(it) }

private fun readOutput(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo): ByteArray =
    try {
        val data = checkNotNull(codec.getOutputBuffer(index))
        data.position(info.offset)
        data.limit(info.offset + info.size)
        data.bytes()
    } finally { codec.releaseOutputBuffer(index, false) }

internal fun annexB(config: ByteArray, frame: ByteArray, key: Boolean): ByteArray {
    fun valid(bytes: ByteArray) = bytes.size >= 4 && bytes[0].toInt() == 0 && bytes[1].toInt() == 0 &&
        (bytes[2].toInt() == 1 || (bytes[2].toInt() == 0 && bytes[3].toInt() == 1))
    require(valid(frame)) { "Encoder did not return Annex B" }
    if (!key || config.isEmpty()) return frame
    require(valid(config))
    return config + frame
}

/** The negotiated profile and level. The OMX encoders of older Android versions refuse a profile without a level. */
internal fun videoFormat(mode: WfdVideoMode) = videoDefaults(mode).apply {
    setInteger(MediaFormat.KEY_PROFILE, if (mode.profile == 1)
        MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline else MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh)
    setInteger(MediaFormat.KEY_LEVEL, when (mode.level) { // Wi-Fi Display level bitmap
        1 -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
        2 -> MediaCodecInfo.CodecProfileLevel.AVCLevel32
        4 -> MediaCodecInfo.CodecProfileLevel.AVCLevel4
        8 -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
        else -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
    })
}

private fun videoDefaults(mode: WfdVideoMode) =
    MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, mode.width, mode.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, WfdFormats.videoBitrate(mode.width, mode.height, mode.fps))
        setInteger(MediaFormat.KEY_FRAME_RATE, mode.fps)
        setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, mode.fps.toFloat())
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }

internal fun aacFormat() = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48000, 2).apply {
    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    setInteger(MediaFormat.KEY_BIT_RATE, 128000)
}

@SuppressLint("MissingPermission")
private fun playbackRecorder(projection: MediaProjection): AudioRecord {
    val config = AudioPlaybackCaptureConfiguration.Builder(projection)
        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
        .addMatchingUsage(AudioAttributes.USAGE_GAME).build()
    val format = AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
    val minimum = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
    check(minimum > 0)
    return AudioRecord.Builder().setAudioPlaybackCaptureConfig(config).setAudioFormat(format)
        .setBufferSizeInBytes(maxOf(19200, minimum * 2)).build()
}
