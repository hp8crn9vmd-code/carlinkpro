package carlinkpro.sdk

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.*
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Consumes one approved MediaProjection. The host owns the foreground service and all consent UI. */
class ScreenCapture(private val projection: MediaProjection, private val densityDpi: Int,
                    private val playback: Boolean = false) {
    private val started = AtomicBoolean()
    private val ending = AtomicBoolean()
    private val syncFrame = AtomicBoolean()
    private val next = ArrayBlockingQueue<Output>(1)
    private var display: VirtualDisplay? = null
    private lateinit var session: ProjectionSession
    private lateinit var pump: Thread
    private val revoked = object : MediaProjection.Callback() {
        override fun onStop() { session.close() }
    }

    init { require(densityDpi > 0) }

    fun start(endpoint: Endpoint, listener: Listener, retries: Int = 2): ProjectionSession {
        require(retries in 0..8)
        check(started.compareAndSet(false, true))
        session = ProjectionSession(endpoint, object : Listener by listener {
            override fun onStream(output: Output) {
                next.clear()
                next.offer(output)
                listener.onStream(output)
            }
            override fun onKeyFrameRequest() {
                syncFrame.set(true)
                listener.onKeyFrameRequest()
            }
            override fun onEvent(event: Event) {
                if (event.phase == Phase.CLOSED) {
                    ending.set(true)
                    pump.interrupt()
                }
                listener.onEvent(event)
            }
        }, retries)
        pump = thread(name = "carlinkpro-capture", isDaemon = true, start = false) {
            try {
                while (!ending.get()) {
                    val target = next.take()
                    if (target.active && !ending.get()) {
                        try { encode(target) }
                        catch (e: Exception) {
                            // A closed route can interrupt a pending media write during recovery.
                            if (target.active) throw e
                        }
                    }
                }
            } catch (_: InterruptedException) {
                if (!ending.get()) session.captureFailed()
            } catch (_: Exception) {
                if (!ending.get()) session.captureFailed()
            } finally {
                runCatching { display?.release() }
                runCatching { projection.unregisterCallback(revoked) }
                runCatching { projection.stop() }
                next.clear()
            }
        }
        try {
            projection.registerCallback(revoked, Handler(Looper.getMainLooper()))
            pump.start()
            return session.start()
        } catch (e: Exception) {
            ending.set(true)
            if (pump.state == Thread.State.NEW) {
                runCatching { projection.unregisterCallback(revoked) }
                runCatching { projection.stop() }
            } else pump.interrupt()
            throw e
        }
    }

    private fun encode(out: Output) {
        val f = out.format
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var surface: android.view.Surface? = null
        var source: AudioRecord? = null
        var audio: AudioWriter? = null
        try {
            configureEncoder(codec, f)
            surface = codec.createInputSurface()
            codec.start()
            if (playback && f.audio != Audio.NONE) {
                source = recorder(projection, f.sampleRate)
                audio = audioWriter(out)
            }
            val previous = display
            if (previous == null) {
                display = checkNotNull(projection.createVirtualDisplay("carlinkpro", f.width, f.height, densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null))
            } else {
                previous.resize(f.width, f.height, densityDpi)
                previous.surface = surface
            }
            val info = MediaCodec.BufferInfo()
            val buffer = ByteArray((f.sampleRate / 100) * 4)
            var firstUs = -1L
            var frames = 0L
            while (!ending.get() && out.active) {
                if (syncFrame.getAndSet(false)) codec.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                })
                val index = codec.dequeueOutputBuffer(info, if (audio == null) 30000L else 5000L)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val format = codec.outputFormat
                    val headers = listOf("csd-0", "csd-1").mapNotNull { format.getByteBuffer(it)?.duplicate()?.copyBytes() }
                    if (headers.any { it.isNotEmpty() }) out.configure(headers.reduce { a, b -> a + b })
                } else if (index >= 0) {
                    val bytes = codec.copyPacket(index, info)
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    if (bytes.isNotEmpty()) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) out.configure(bytes)
                        else if (key || firstUs >= 0) {
                            val sent = out.video(bytes, info.presentationTimeUs, key)
                            if (sent && firstUs < 0) {
                                firstUs = info.presentationTimeUs
                                source?.startRecording()
                            } else if (!sent && firstUs < 0) syncFrame.set(true)
                        }
                    }
                }
                if (firstUs >= 0 && source != null && audio != null) {
                    val size = source.read(buffer, 0, buffer.size, AudioRecord.READ_NON_BLOCKING)
                    check(size >= 0 && size % 4 == 0)
                    if (size > 0) {
                        audio.write(buffer, size, firstUs + frames * 1_000_000L / f.sampleRate)
                        frames += size / 4
                    }
                }
            }
        } finally {
            runCatching { display?.surface = null }
            runCatching { source?.stop() }
            runCatching { source?.release() }
            runCatching { audio?.close() }
            runCatching { surface?.release() }
            codec.release()
        }
    }
}

/**
 * Configures [codec] for [f]. The negotiated profile is requested with a matching level: the OMX encoders of older
 * Android versions refuse a profile without one. An encoder that still refuses both is reset and configured with its
 * own defaults, which for AVC is the baseline profile.
 */
internal fun configureEncoder(codec: MediaCodec, f: Format) {
    try {
        codec.configure(encoderFormat(f), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    } catch (e: RuntimeException) {
        // IllegalArgumentException for a refused key, MediaCodec.CodecException for a refused configuration.
        if (e !is IllegalArgumentException && e !is IllegalStateException) throw e
        codec.reset()
        codec.configure(defaultsFormat(f), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
    }
}

internal fun encoderFormat(f: Format): MediaFormat = defaultsFormat(f).apply {
    setInteger(MediaFormat.KEY_PROFILE, when (f.avc) {
        Avc.BASELINE -> MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline
        Avc.CONSTRAINED_HIGH -> MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh
        Avc.CONSTRAINED_BASELINE -> MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline
    })
    setInteger(MediaFormat.KEY_LEVEL, avcLevel(f))
}

/** The negotiated size, frame rate and bitrate, with the encoder's own profile and level. */
private fun defaultsFormat(f: Format): MediaFormat =
    MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, f.width, f.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_FRAME_RATE, f.fps)
        setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, f.fps.toFloat())
        setInteger(MediaFormat.KEY_BIT_RATE, f.bitrate)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }

/** The lowest Wi-Fi Display H.264 level (3.1 to 4.2, ITU-T H.264 table A-1) whose limits fit [f]. */
internal fun avcLevel(f: Format): Int {
    val frame = ((f.width + 15) / 16).toLong() * ((f.height + 15) / 16)
    val rate = frame * f.fps
    val kbps = (f.bitrate.toLong() + 999) / 1000
    val levels = listOf( // level, max frame size in macroblocks, max macroblocks per second, max kbit/s
        listOf(MediaCodecInfo.CodecProfileLevel.AVCLevel31, 3600, 108000, 14000),
        listOf(MediaCodecInfo.CodecProfileLevel.AVCLevel32, 5120, 216000, 20000),
        listOf(MediaCodecInfo.CodecProfileLevel.AVCLevel4, 8192, 245760, 20000))
    return levels.firstOrNull { (_, size, speed, bits) -> frame <= size && rate <= speed && kbps <= bits }?.get(0)
        ?: MediaCodecInfo.CodecProfileLevel.AVCLevel42
}

private fun ByteBuffer.copyBytes() = ByteArray(remaining()).also { get(it) }

internal fun MediaCodec.copyPacket(index: Int, info: MediaCodec.BufferInfo): ByteArray = try {
    checkNotNull(getOutputBuffer(index)).apply {
        position(info.offset)
        limit(info.offset + info.size)
    }.copyBytes()
} finally { releaseOutputBuffer(index, false) }

@SuppressLint("MissingPermission")
private fun recorder(projection: MediaProjection, rate: Int): AudioRecord {
    val channels = AudioFormat.CHANNEL_IN_STEREO
    val encoding = AudioFormat.ENCODING_PCM_16BIT
    val minimum = AudioRecord.getMinBufferSize(rate, channels, encoding)
    check(minimum > 0)
    val playback = AudioPlaybackCaptureConfiguration.Builder(projection)
        .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).build()
    return AudioRecord.Builder()
        .setAudioPlaybackCaptureConfig(playback)
        .setBufferSizeInBytes(maxOf(2 * minimum, (rate / 10) * 4))
        .setAudioFormat(AudioFormat.Builder().setChannelMask(channels).setEncoding(encoding).setSampleRate(rate).build())
        .build()
}

internal fun interface AudioWriter : AutoCloseable {
    fun write(buffer: ByteArray, size: Int, timestampUs: Long)
    override fun close() {}
}

internal fun pcmWriter(out: Output) = AudioWriter { bytes, size, time ->
    out.audio(if (bytes.size == size) bytes else bytes.copyOf(size), time)
}
