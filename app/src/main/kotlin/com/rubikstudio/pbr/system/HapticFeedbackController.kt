package com.rubikstudio.pbr.system

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Umpan balik haptik presisi. Kompatibel API 24 s.d. 34+:
 * - API 31+  : VibratorManager.defaultVibrator
 * - API 24-30: Vibrator dari VIBRATOR_SERVICE
 * Semua pemanggilan dibungkus try/catch (termasuk SecurityException jika izin VIBRATE belum ada).
 */
class HapticFeedbackController(context: Context) {

    /** Jika false, semua getaran diabaikan. */
    @Volatile
    var enabled: Boolean = true

    private val vibrator: Vibrator? = resolveVibrator(context)

    private val supported: Boolean = try {
        vibrator?.hasVibrator() == true
    } catch (ignored: Throwable) {
        false
    }

    private val amplitudeControl: Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) vibrator?.hasAmplitudeControl() == true else false
    } catch (ignored: Throwable) {
        false
    }

    /** Getaran mikro tajam 10 ms saat lapisan mengunci ke grid. */
    @Suppress("DEPRECATION")
    fun vibrateSnap() {
        val v = vibrator ?: return
        if (!enabled || !supported) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (amplitudeControl) {
                    VibrationEffect.createOneShot(SNAP_MS, 200)
                } else {
                    VibrationEffect.createOneShot(SNAP_MS, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                v.vibrate(effect)
            } else {
                v.vibrate(SNAP_MS)
            }
        } catch (ignored: Throwable) {
        }
    }

    /** Pola perayaan 3 ketukan singkat saat puzzle selesai. */
    @Suppress("DEPRECATION")
    fun vibrateSolved() {
        val v = vibrator ?: return
        if (!enabled || !supported) return
        try {
            val timings = longArrayOf(0L, 35L, 60L, 35L, 60L, 55L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (amplitudeControl) {
                    val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255)
                    VibrationEffect.createWaveform(timings, amplitudes, -1)
                } else {
                    VibrationEffect.createWaveform(timings, -1)
                }
                v.vibrate(effect)
            } else {
                v.vibrate(timings, -1)
            }
        } catch (ignored: Throwable) {
        }
    }

    /** Menghentikan getaran yang sedang berjalan. */
    fun cancel() {
        try {
            vibrator?.cancel()
        } catch (ignored: Throwable) {
        }
    }

    private fun resolveVibrator(context: Context): Vibrator? {
        return try {
            val app = context.applicationContext ?: context
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (ignored: Throwable) {
            null
        }
    }

    private companion object {
        const val SNAP_MS = 10L
    }
}
