package com.rubikstudio.pbr

import android.app.Activity
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.MotionEvent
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

        val initialAudio = statsRepo.isAudioEnabled()
        audioEngine.enabled = initialAudio
        hapticController.enabled = initialAudio

        renderer = RubiksGLRenderer(puzzleController)
        glSurfaceView = object : GLSurfaceView(this) {
            override fun onTouchEvent(event: MotionEvent): Boolean {
                return renderer.onTouchEvent(event) || super.onTouchEvent(event)
            }
        }.apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 8)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            preserveEGLContextOnPause = true
        }

        tutorialDialog = TutorialDialogView(this, statsRepo)

        hudOverlay = HudOverlayView(this, puzzleController).apply {
            isAudioEnabled = initialAudio
            onResetCamera = {
                renderer.resetCamera()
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
        if (!statsRepo.isFirstLaunchTutorialDone()) {
            tutorialDialog.show(rootContainer)
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::tutorialDialog.isInitialized && tutorialDialog.parent != null && tutorialDialog.handleBackPress()) {
            return
        }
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
        audioEngine.release()
        super.onDestroy()
    }
}
