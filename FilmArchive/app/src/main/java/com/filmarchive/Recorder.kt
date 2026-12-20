package com.filmarchive

import android.content.ContentValues
import android.content.Context
import android.media.*
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Surface
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Surface-input video encoder (H.264/H.265) + AAC audio, muxed into MP4 in Movies/FilmArchive. */
class Recorder(
    private val ctx: Context, val w: Int, val h: Int, val fps: Int,
    private val mime: String, bitrate: Int, wantAudio: Boolean
) {
    @Volatile var baseNs = -1L
    val inputSurface: Surface
    val startedAtMs = SystemClock.elapsedRealtime()
    var videoFrames = 0
        private set
    val hasAudio: Boolean

    private val vEnc: MediaCodec = MediaCodec.createEncoderByType(mime)
    private var aEnc: MediaCodec? = null
    private var audioRec: AudioRecord? = null
    private var audioThread: Thread? = null
    private val muxer: MediaMuxer
    private val pfd: ParcelFileDescriptor
    private val uri: Uri
    private var vTrack = -1
    private var aTrack = -1
    private var started = false
    private val lock = Any()
    private class Pending(val track: Int, val data: ByteBuffer, val info: MediaCodec.BufferInfo)
    private val pending = ArrayList<Pending>()
    @Volatile private var stopAudio = false
    private val rate = 48000

    init {
        val f = MediaFormat.createVideoFormat(mime, w, h)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
        f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        vEnc.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = vEnc.createInputSurface()
        vEnc.start()

        var ar: AudioRecord? = null
        if (wantAudio) {
            try {
                val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                ar = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 16384) * 2)
                if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); ar = null }
            } catch (e: Exception) { ar = null }
        }
        audioRec = ar
        hasAudio = ar != null
        if (ar != null) {
            val e = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1)
            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            af.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            e.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            e.start(); aEnc = e
        }

        val name = "FilmArchive_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FilmArchive")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        uri = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv)
            ?: throw IllegalStateException("MediaStore insert failed")
        pfd = ctx.contentResolver.openFileDescriptor(uri, "rw") ?: throw IllegalStateException("Cannot open output")
        muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    }

    fun start() {
        if (audioRec == null) return
        audioThread = Thread({ audioLoop() }, "film-audio").also { it.start() }
    }

    private fun maybeStart() {
        if (!started && vTrack >= 0 && (!hasAudio || aTrack >= 0)) {
            muxer.start(); started = true
            for (p in pending) muxer.writeSampleData(p.track, p.data, p.info)
            pending.clear()
        }
    }

    private fun write(track: Int, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            if (!started) {
                val copy = ByteBuffer.allocate(info.size); copy.put(buf); copy.flip()
                val i = MediaCodec.BufferInfo(); i.set(0, info.size, info.presentationTimeUs, info.flags)
                pending.add(Pending(track, copy, i))
            } else muxer.writeSampleData(track, buf, info)
        }
    }

    /** Call on the GL thread after each encoded frame (end=true after EOS was signalled). */
    fun drainVideo(end: Boolean) {
        val info = MediaCodec.BufferInfo()
        val deadline = SystemClock.elapsedRealtime() + 4000
        while (true) {
            val idx = vEnc.dequeueOutputBuffer(info, if (end) 10_000 else 0)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end || SystemClock.elapsedRealtime() > deadline) return
                continue
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(lock) { vTrack = muxer.addTrack(vEnc.outputFormat); maybeStart() }
                continue
            }
            if (idx < 0) continue
            val buf = vEnc.getOutputBuffer(idx)!!
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
            if (info.size > 0 && vTrack >= 0) {
                buf.position(info.offset); buf.limit(info.offset + info.size)
                write(vTrack, buf, info); videoFrames++
            }
            vEnc.releaseOutputBuffer(idx, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    private fun drainAudio(enc: MediaCodec, wait: Boolean): Boolean {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val idx = enc.dequeueOutputBuffer(info, if (wait) 10_000 else 0)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) return false
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized(lock) { aTrack = muxer.addTrack(enc.outputFormat); maybeStart() }
                continue
            }
            if (idx < 0) continue
            val buf = enc.getOutputBuffer(idx)!!
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
            if (info.size > 0 && aTrack >= 0) {
                buf.position(info.offset); buf.limit(info.offset + info.size)
                write(aTrack, buf, info)
            }
            enc.releaseOutputBuffer(idx, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
        }
    }

    /**
     * Audio PTS is derived from the AudioRecord capture clock (BOOTTIME) and expressed relative to the first video
     * frame's sensor timestamp, so A/V share one timeline when the camera uses a REALTIME timestamp source.
     */
    private fun audioLoop() {
        val rec = audioRec ?: return; val enc = aEnc ?: return
        val buf = ByteArray(4096)
        var frames = 0L
        var a0 = -1L
        val ts = AudioTimestamp()
        rec.startRecording()
        while (!stopAudio) {
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) continue
            val nFrames = n / 2
            val base = baseNs
            if (base >= 0) {
                if (a0 < 0) {
                    a0 = if (rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS)
                        ts.nanoTime - ts.framePosition * 1_000_000_000L / rate
                    else SystemClock.elapsedRealtimeNanos() - (frames + nFrames) * 1_000_000_000L / rate
                }
                val rel = a0 + frames * 1_000_000_000L / rate - base
                if (rel >= 0) {
                    val ii = enc.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = enc.getInputBuffer(ii)!!; ib.clear(); ib.put(buf, 0, n)
                        enc.queueInputBuffer(ii, 0, n, rel / 1000, 0)
                    }
                }
            }
            frames += nFrames
            drainAudio(enc, false)
        }
        rec.stop()
        val ii = enc.dequeueInputBuffer(100_000)
        if (ii >= 0) enc.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        val deadline = SystemClock.elapsedRealtime() + 3000
        while (SystemClock.elapsedRealtime() < deadline) if (drainAudio(enc, true)) break
    }

    fun finish() {
        try { vEnc.signalEndOfInputStream() } catch (_: Exception) {}
        try { drainVideo(true) } catch (_: Exception) {}
        stopAudio = true
        try { audioThread?.join(4000) } catch (_: Exception) {}
        try { vEnc.stop() } catch (_: Exception) {}
        vEnc.release()
        try { aEnc?.stop() } catch (_: Exception) {}
        aEnc?.release(); audioRec?.release()
        var ok = false
        synchronized(lock) {
            try { if (started) { muxer.stop(); ok = true } } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}
        }
        try { pfd.close() } catch (_: Exception) {}
        if (ok) {
            val cv = ContentValues(); cv.put(MediaStore.Video.Media.IS_PENDING, 0)
            ctx.contentResolver.update(uri, cv, null, null)
        } else ctx.contentResolver.delete(uri, null, null)
    }
}
