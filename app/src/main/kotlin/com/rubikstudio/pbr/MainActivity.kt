package com.rubikstudio.pbr

import android.app.Activity
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.rubikstudio.pbr.engine.PuzzleController
import com.rubikstudio.pbr.render.RubiksGLRenderer
import com.rubikstudio.pbr.system.HapticFeedbackController
import com.rubikstudio.pbr.system.SaveStatsRepository
import com.rubikstudio.pbr.system.TactileAudioEngine
import com.rubikstudio.pbr.system.TutorialDialogView
import com.rubikstudio.pbr.ui.HudOverlayView

class MainActivity : Activity() {

    private lateinit var rootContainer: FrameLayout
    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var puzzleController: PuzzleController
    private lateinit var renderer: RubiksGLRenderer
    private lateinit var hudOverlay: HudOverlayView
    private lateinit var audioEngine: TactileAudioEngine
    private lateinit var hapticController: HapticFeedbackController
    private lateinit var statsRepo: SaveStatsRepository
    private lateinit var tutorialDialog: TutorialDialogView

    // Disimpan sebagai Any? agar kelas API 33 tidak dirujuk pada field di perangkat lama.
    private var backInvokedCallback: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        statsRepo = SaveStatsRepository(this)
        puzzleController = PuzzleController()
        audioEngine = TactileAudioEngine()
        hapticController = HapticFeedbackController(this)

        restoreLastSession()

        val initialAudio = statsRepo.isAudioEnabled()
        audioEngine.enabled = initialAudio
        hapticController.enabled = initialAudio

        renderer = RubiksGLRenderer(puzzleController)
        glSurfaceView = GLSurfaceView(this)
        // attachTo: ES3 + MsaaConfigChooser(4) + renderer + RENDERMODE_CONTINUOUSLY + touch listener.
        renderer.attachTo(glSurfaceView)
        glSurfaceView.preserveEGLContextOnPause = true

        tutorialDialog = TutorialDialogView(this, statsRepo)

        hudOverlay = HudOverlayView(this, puzzleController).apply {
            isAudioEnabled = initialAudio
            onResetCamera = {
                renderer.resetCamera()
            }
            onZoomIn = {
                renderer.zoomIn()
            }
            onZoomOut = {
                renderer.zoomOut()
            }
            onToggleAudio = {
                val nextState = !isAudioEnabled
                isAudioEnabled = nextState
                audioEngine.enabled = nextState
                hapticController.enabled = nextState
                statsRepo.setAudioEnabled(nextState)
            }
            onOpenTutorial = {
                if (tutorialDialog.parent == null) {
                    tutorialDialog.show(rootContainer)
                }
            }
        }

        puzzleController.onSliceSnapped = { move ->
            audioEngine.playTurnClick(move.label.endsWith("2"))
            hapticController.vibrateSnap()
        }

        puzzleController.onPuzzleSolved = { type, elapsedMillis, _ ->
            audioEngine.playSolvedFanfare()
            hapticController.vibrateSolved()
            statsRepo.recordSolve(type, elapsedMillis)
        }

        rootContainer = FrameLayout(this).apply {
            addView(
                glSurfaceView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                hudOverlay,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        }

        setContentView(rootContainer)
        registerBackHandler()
        if (!statsRepo.isFirstLaunchTutorialDone()) {
            tutorialDialog.show(rootContainer)
        }
    }

    /** Pulihkan sesi terakhir; bila data rusak, minimal pulihkan tipe puzzle & finish. */
    private fun restoreLastSession() {
        try {
            val session = statsRepo.loadLastSession() ?: return
            val ok = puzzleController.importSaveData(session.serializedState)
            if (!ok) {
                puzzleController.selectPuzzle(session.puzzleType)
                puzzleController.selectFinish(session.finish)
            }
        } catch (_: Throwable) {
            // sesi rusak diabaikan; mulai dari keadaan awal
        }
    }

    /** True bila back sudah dikonsumsi oleh dialog tutorial atau HUD. */
    private fun consumeBack(): Boolean {
        if (::tutorialDialog.isInitialized && tutorialDialog.parent != null && tutorialDialog.handleBackPress()) {
            return true
        }
        if (::hudOverlay.isInitialized && hudOverlay.handleBackPress()) {
            return true
        }
        return false
    }

    /** API 33+: OnBackInvokedCallback (predictive back, targetSdk 34). Di bawahnya lewat onBackPressed. */
    private fun registerBackHandler() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = OnBackInvokedCallback {
                if (!consumeBack()) finish()
            }
            backInvokedCallback = cb
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (consumeBack()) return
        super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        glSurfaceView.onResume()
    }

    override fun onPause() {
        try {
            statsRepo.saveLastSession(
                puzzleController.currentPuzzleType,
                puzzleController.currentFinish,
                puzzleController.exportSaveData()
            )
        } catch (_: Throwable) {
        }
        glSurfaceView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            val cb = backInvokedCallback
            if (cb is OnBackInvokedCallback) {
                try {
                    onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb)
                } catch (_: Throwable) {
                }
            }
            backInvokedCallback = null
        }
        audioEngine.release()
        super.onDestroy()
    }
}
