package com.rubikstudio.pbr.system

import android.content.Context
import android.content.SharedPreferences
import com.rubikstudio.pbr.core.FinishMaterial
import com.rubikstudio.pbr.core.PuzzleType

/**
 * Penyimpanan rekor, preferensi, dan sesi terakhir via SharedPreferences "rubik_studio_pbr_prefs".
 * Semua pembacaan/penulisan aman dari exception; nilai korup otomatis jatuh ke default.
 */
class SaveStatsRepository(context: Context) {

    /** Sesi permainan terakhir yang dapat dipulihkan. */
    data class SavedSession(
        val puzzleType: PuzzleType,
        val finish: FinishMaterial,
        val serializedState: String
    )

    private val prefs: SharedPreferences =
        (context.applicationContext ?: context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------
    // Rekor & jumlah penyelesaian per PuzzleType
    // ------------------------------------------------------------------

    /** Waktu tercepat (ms) atau null jika belum ada rekor. */
    fun getBestTimeMs(type: PuzzleType): Long? {
        return try {
            val v = prefs.getLong(KEY_BEST_PREFIX + type.name, NO_RECORD)
            if (v > 0L) v else null
        } catch (ignored: Throwable) {
            null
        }
    }

    fun getSolveCount(type: PuzzleType): Int {
        return try {
            prefs.getInt(KEY_COUNT_PREFIX + type.name, 0).coerceAtLeast(0)
        } catch (ignored: Throwable) {
            0
        }
    }

    fun getTotalSolveCount(): Int {
        var total = 0
        try {
            for (t in PuzzleType.values()) {
                total += getSolveCount(t)
            }
        } catch (ignored: Throwable) {
        }
        return total
    }

    /**
     * Mencatat satu penyelesaian. Mengembalikan true jika [timeMs] adalah rekor baru.
     * Waktu <= 0 tetap dihitung sebagai penyelesaian tetapi tidak menjadi rekor.
     */
    fun recordSolve(type: PuzzleType, timeMs: Long): Boolean {
        synchronized(this) {
            return try {
                val count = getSolveCount(type)
                val best = getBestTimeMs(type)
                val isNewBest = timeMs > 0L && (best == null || timeMs < best)
                val editor = prefs.edit().putInt(KEY_COUNT_PREFIX + type.name, count + 1)
                if (isNewBest) {
                    editor.putLong(KEY_BEST_PREFIX + type.name, timeMs)
                }
                editor.apply()
                isNewBest
            } catch (ignored: Throwable) {
                false
            }
        }
    }

    /** Menghapus seluruh rekor dan jumlah penyelesaian (preferensi lain tidak disentuh). */
    fun resetAllStats() {
        try {
            val editor = prefs.edit()
            for (t in PuzzleType.values()) {
                editor.remove(KEY_BEST_PREFIX + t.name)
                editor.remove(KEY_COUNT_PREFIX + t.name)
            }
            editor.apply()
        } catch (ignored: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // Pilihan terakhir
    // ------------------------------------------------------------------

    fun getLastPuzzleType(): PuzzleType? = readPuzzleType(KEY_LAST_PUZZLE)

    fun setLastPuzzleType(type: PuzzleType) {
        putString(KEY_LAST_PUZZLE, type.name)
    }

    fun getLastFinishMaterial(): FinishMaterial? = readFinish(KEY_LAST_FINISH)

    fun setLastFinishMaterial(finish: FinishMaterial) {
        putString(KEY_LAST_FINISH, finish.name)
    }

    // ------------------------------------------------------------------
    // Audio, haptik, tutorial
    // ------------------------------------------------------------------

    fun isAudioEnabled(): Boolean = getBoolean(KEY_AUDIO_ENABLED, true)

    fun setAudioEnabled(enabled: Boolean) {
        putBoolean(KEY_AUDIO_ENABLED, enabled)
    }

    fun isHapticsEnabled(): Boolean = getBoolean(KEY_HAPTICS_ENABLED, true)

    fun setHapticsEnabled(enabled: Boolean) {
        putBoolean(KEY_HAPTICS_ENABLED, enabled)
    }

    fun isFirstLaunchTutorialDone(): Boolean = getBoolean(KEY_TUTORIAL_DONE, false)

    fun setFirstLaunchTutorialDone(done: Boolean = true) {
        putBoolean(KEY_TUTORIAL_DONE, done)
    }

    // ------------------------------------------------------------------
    // Sesi permainan terakhir
    // ------------------------------------------------------------------

    fun saveLastSession(type: PuzzleType, finish: FinishMaterial, serializedState: String) {
        if (serializedState.isEmpty() || serializedState.length > MAX_STATE_CHARS) return
        try {
            prefs.edit()
                .putString(KEY_SESSION_TYPE, type.name)
                .putString(KEY_SESSION_FINISH, finish.name)
                .putString(KEY_SESSION_STATE, serializedState)
                .putString(KEY_LAST_PUZZLE, type.name)
                .putString(KEY_LAST_FINISH, finish.name)
                .apply()
        } catch (ignored: Throwable) {
        }
    }

    fun loadLastSession(): SavedSession? {
        return try {
            val type = readPuzzleType(KEY_SESSION_TYPE) ?: return null
            val finish = readFinish(KEY_SESSION_FINISH) ?: return null
            val state = prefs.getString(KEY_SESSION_STATE, null)
            if (state.isNullOrEmpty()) null else SavedSession(type, finish, state)
        } catch (ignored: Throwable) {
            null
        }
    }

    fun clearLastSession() {
        try {
            prefs.edit()
                .remove(KEY_SESSION_TYPE)
                .remove(KEY_SESSION_FINISH)
                .remove(KEY_SESSION_STATE)
                .apply()
        } catch (ignored: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // Helper internal
    // ------------------------------------------------------------------

    private fun readPuzzleType(key: String): PuzzleType? {
        return try {
            val name = prefs.getString(key, null) ?: return null
            PuzzleType.values().firstOrNull { it.name == name }
        } catch (ignored: Throwable) {
            null
        }
    }

    private fun readFinish(key: String): FinishMaterial? {
        return try {
            val name = prefs.getString(key, null) ?: return null
            FinishMaterial.values().firstOrNull { it.name == name }
        } catch (ignored: Throwable) {
            null
        }
    }

    private fun getBoolean(key: String, default: Boolean): Boolean {
        return try {
            prefs.getBoolean(key, default)
        } catch (ignored: Throwable) {
            default
        }
    }

    private fun putBoolean(key: String, value: Boolean) {
        try {
            prefs.edit().putBoolean(key, value).apply()
        } catch (ignored: Throwable) {
        }
    }

    private fun putString(key: String, value: String) {
        try {
            prefs.edit().putString(key, value).apply()
        } catch (ignored: Throwable) {
        }
    }

    companion object {
        const val PREFS_NAME = "rubik_studio_pbr_prefs"

        private const val NO_RECORD = -1L
        private const val MAX_STATE_CHARS = 500_000

        private const val KEY_BEST_PREFIX = "best_time_ms_"
        private const val KEY_COUNT_PREFIX = "solve_count_"
        private const val KEY_LAST_PUZZLE = "last_puzzle_type"
        private const val KEY_LAST_FINISH = "last_finish_material"
        private const val KEY_AUDIO_ENABLED = "audio_enabled"
        private const val KEY_HAPTICS_ENABLED = "haptics_enabled"
        private const val KEY_TUTORIAL_DONE = "first_launch_tutorial_done"
        private const val KEY_SESSION_TYPE = "session_puzzle_type"
        private const val KEY_SESSION_FINISH = "session_finish_material"
        private const val KEY_SESSION_STATE = "session_serialized_state"
    }
}
