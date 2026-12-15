package com.rubikstudio.pbr.system

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.Random
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Synthesizer audio prosedural (PCM 16-bit mono 44.1 kHz) tanpa file mp3/wav eksternal.
 *
 * Semua buffer dibangkitkan secara matematis di thread latar saat inisialisasi, lalu
 * dimuat ke AudioTrack MODE_STATIC. Pemutaran dilakukan di thread audio khusus sehingga
 * tidak pernah memblokir UI thread. Seluruh operasi dibungkus try/catch agar aman di
 * semua perangkat (API 24+). Variasi pitch acak memakai setPlaybackRate agar terasa organik.
 */
class TactileAudioEngine {

    /** Jika false, semua perintah putar diabaikan. */
    @Volatile
    var enabled: Boolean = true

    private class Slot(val track: AudioTrack)

    private val lock = Any()
    private val random = Random()

    @Volatile private var released = false
    @Volatile private var turnSlot: Slot? = null
    @Volatile private var doubleTurnSlot: Slot? = null
    @Volatile private var scrambleSlot: Slot? = null
    @Volatile private var fanfareSlot: Slot? = null

    private val executor: ExecutorService = Executors.newSingleThreadExecutor(ThreadFactory { task ->
        val thread = Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (ignored: Throwable) {
            }
            task.run()
        }, "TactileAudioEngine")
        thread.isDaemon = true
        thread
    })

    init {
        try {
            executor.execute { buildSounds() }
        } catch (ignored: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // API publik
    // ------------------------------------------------------------------

    /** Klik magnetic detent renyah. Putaran 180° (double) terdengar lebih berat & berlapis. */
    fun playTurnClick(isDoubleTurn: Boolean) {
        if (isDoubleTurn) {
            submit(doubleTurnSlot, 0.90f + random.nextFloat() * 0.10f, 1.0f)
        } else {
            submit(turnSlot, 0.94f + random.nextFloat() * 0.13f, 0.95f)
        }
    }

    /** Klik cepat yang lebih lembut untuk animasi mengacak. */
    fun playScrambleTick() {
        submit(scrambleSlot, 0.95f + random.nextFloat() * 0.15f, 0.70f)
    }

    /** Akor harmonik kaca kristal hangat saat puzzle selesai. */
    fun playSolvedFanfare() {
        submit(fanfareSlot, 1.0f, 1.0f)
    }

    /** Melepas seluruh AudioTrack dan thread. Aman dipanggil berkali-kali. */
    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            releaseSlot(turnSlot)
            releaseSlot(doubleTurnSlot)
            releaseSlot(scrambleSlot)
            releaseSlot(fanfareSlot)
            turnSlot = null
            doubleTurnSlot = null
            scrambleSlot = null
            fanfareSlot = null
        }
        try {
            executor.shutdownNow()
        } catch (ignored: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // Pemutaran
    // ------------------------------------------------------------------

    private fun submit(slot: Slot?, rateFactor: Float, volume: Float) {
        if (!enabled || released) return
        val target = slot ?: return
        try {
            executor.execute { fire(target, rateFactor, volume) }
        } catch (ignored: RejectedExecutionException) {
        } catch (ignored: Throwable) {
        }
    }

    private fun fire(slot: Slot, rateFactor: Float, volume: Float) {
        synchronized(lock) {
            if (released) return
            val track = slot.track
            try {
                try {
                    track.stop()
                } catch (ignored: Throwable) {
                }
                try {
                    track.reloadStaticData()
                } catch (ignored: Throwable) {
                }
                try {
                    track.playbackRate = (SAMPLE_RATE * rateFactor).toInt()
                } catch (ignored: Throwable) {
                }
                try {
                    track.setVolume(volume)
                } catch (ignored: Throwable) {
                }
                track.play()
            } catch (ignored: Throwable) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Pembuatan buffer & AudioTrack
    // ------------------------------------------------------------------

    private fun buildSounds() {
        val turn = createSlot(synthTurnClick(false))
        val dbl = createSlot(synthTurnClick(true))
        val scramble = createSlot(synthScrambleTick())
        val fanfare = createSlot(synthFanfare())
        synchronized(lock) {
            if (released) {
                releaseSlot(turn)
                releaseSlot(dbl)
                releaseSlot(scramble)
                releaseSlot(fanfare)
                return
            }
            turnSlot = turn
            doubleTurnSlot = dbl
            scrambleSlot = scramble
            fanfareSlot = fanfare
        }
    }

    private fun createSlot(samples: ShortArray): Slot? {
        var track: AudioTrack? = null
        try {
            if (samples.isEmpty()) return null
            val bytes = samples.size * 2
            val built = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track = built
            if (built.state == AudioTrack.STATE_UNINITIALIZED) {
                built.release()
                return null
            }
            val written = built.write(samples, 0, samples.size)
            if (written <= 0 || built.state != AudioTrack.STATE_INITIALIZED) {
                built.release()
                return null
            }
            return Slot(built)
        } catch (ignored: Throwable) {
            try {
                track?.release()
            } catch (ignored2: Throwable) {
            }
            return null
        }
    }

    private fun releaseSlot(slot: Slot?) {
        if (slot == null) return
        try {
            slot.track.stop()
        } catch (ignored: Throwable) {
        }
        try {
            slot.track.release()
        } catch (ignored: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // DSP: sintesis suara
    // ------------------------------------------------------------------

    private fun synthTurnClick(isDouble: Boolean): ShortArray {
        val seconds = if (isDouble) 0.20 else 0.10
        val buf = FloatArray((seconds * SAMPLE_RATE).toInt())
        if (isDouble) {
            renderDetent(buf, 0.0, 1.0, 0.95, 11L)
            renderDetent(buf, 0.068, 0.90, 1.05, 23L)
        } else {
            renderDetent(buf, 0.0, 1.0, 1.0, 7L)
        }
        return toPcm(buf, 0.85f, 0.006)
    }

    /** Satu klik magnetic detent: impuls transien + resonansi akrilik/logam + thump magnet. */
    private fun renderDetent(buf: FloatArray, offset: Double, intensity: Double, pitch: Double, seed: Long) {
        addNoiseBurst(buf, offset, 0.90 * intensity, 0.0013, seed)
        addDamped(buf, offset, 2350.0 * pitch, 0.55 * intensity, 0.011, 0.0003)
        addDamped(buf, offset, 3980.0 * pitch, 0.30 * intensity, 0.006, 0.0002)
        addDamped(buf, offset, 6100.0 * pitch, 0.12 * intensity, 0.003, 0.0002)
        addDamped(buf, offset, 420.0 * pitch, 0.45 * intensity, 0.016, 0.0004)
        addDamped(buf, offset + 0.0006, 180.0 * pitch, 0.22 * intensity, 0.020, 0.0008)
    }

    private fun synthScrambleTick(): ShortArray {
        val buf = FloatArray((0.045 * SAMPLE_RATE).toInt())
        addNoiseBurst(buf, 0.0, 0.35, 0.0009, 5L)
        addDamped(buf, 0.0, 1700.0, 0.30, 0.004, 0.0003)
        addDamped(buf, 0.0, 2900.0, 0.12, 0.0025, 0.0002)
        addDamped(buf, 0.0, 320.0, 0.20, 0.008, 0.0004)
        return toPcm(buf, 0.50f, 0.004)
    }

    private fun synthFanfare(): ShortArray {
        val buf = FloatArray((2.2 * SAMPLE_RATE).toInt())
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.50)
        val starts = doubleArrayOf(0.0, 0.085, 0.17, 0.255)
        for (i in notes.indices) {
            addGlassVoice(buf, starts[i], notes[i], 1.0)
        }
        addGlassVoice(buf, 0.0, 261.63, 0.55)
        addGlassVoice(buf, 0.255, 1318.51, 0.35)
        addNoiseBurst(buf, 0.0, 0.10, 0.0025, 91L)
        return toPcm(buf, 0.85f, 0.12)
    }

    /** Satu nada kaca kristal: fundamental + chorus detune + partial inharmonik khas kaca. */
    private fun addGlassVoice(buf: FloatArray, start: Double, freq: Double, gain: Double) {
        addDamped(buf, start, freq, 0.50 * gain, 1.10, 0.006)
        addDamped(buf, start, freq * 1.0035, 0.28 * gain, 1.00, 0.006)
        addDamped(buf, start, freq * 0.9965, 0.28 * gain, 1.00, 0.006)
        addDamped(buf, start, freq * 2.0, 0.16 * gain, 0.65, 0.004)
        addDamped(buf, start, freq * 2.76, 0.07 * gain, 0.40, 0.003)
        addDamped(buf, start, freq * 5.40, 0.025 * gain, 0.20, 0.002)
    }

    /** Menambahkan sinusoida teredam eksponensial ke buffer. */
    private fun addDamped(
        buf: FloatArray,
        startSec: Double,
        freq: Double,
        amp: Double,
        tauSec: Double,
        attackSec: Double
    ) {
        val start = (startSec * SAMPLE_RATE).toInt()
        if (start < 0 || start >= buf.size) return
        val length = min(buf.size - start, (tauSec * 7.0 * SAMPLE_RATE).toInt())
        val w = 2.0 * PI * freq / SAMPLE_RATE
        for (i in 0 until length) {
            val t = i.toDouble() / SAMPLE_RATE
            val attack = if (attackSec > 0.0 && t < attackSec) t / attackSec else 1.0
            val env = exp(-t / tauSec) * attack
            buf[start + i] += (amp * env * sin(w * i)).toFloat()
        }
    }

    /** Burst noise yang di-high-pass (differencer) sebagai transien klik. */
    private fun addNoiseBurst(buf: FloatArray, startSec: Double, amp: Double, tauSec: Double, seed: Long) {
        val start = (startSec * SAMPLE_RATE).toInt()
        if (start < 0 || start >= buf.size) return
        val length = min(buf.size - start, (tauSec * 8.0 * SAMPLE_RATE).toInt())
        val rnd = Random(seed)
        var prev = 0.0
        for (i in 0 until length) {
            val n = rnd.nextDouble() * 2.0 - 1.0
            val hp = n - prev
            prev = n
            val t = i.toDouble() / SAMPLE_RATE
            buf[start + i] += (amp * exp(-t / tauSec) * hp * 0.5).toFloat()
        }
    }

    /** Fade-out, normalisasi puncak, lalu konversi ke PCM 16-bit. */
    private fun toPcm(buf: FloatArray, targetPeak: Float, fadeOutSec: Double): ShortArray {
        if (buf.isEmpty()) return ShortArray(0)
        val fadeLen = min(buf.size, max(1, (fadeOutSec * SAMPLE_RATE).toInt()))
        for (i in 0 until fadeLen) {
            buf[buf.size - 1 - i] *= i.toFloat() / fadeLen.toFloat()
        }
        var peak = 0f
        for (v in buf) {
            peak = max(peak, abs(v))
        }
        val scale = if (peak > 1e-6f) targetPeak / peak else 0f
        val out = ShortArray(buf.size)
        for (i in buf.indices) {
            val v = (buf[i] * scale * 32767f).toInt()
            out[i] = v.coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private companion object {
        const val SAMPLE_RATE = 44100
    }
}
