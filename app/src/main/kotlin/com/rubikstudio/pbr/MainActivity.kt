package com.rubikstudio.pbr

import android.app.Activity
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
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
import java.lang.reflect.Method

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

    // Zoom ke renderer dipanggil lewat refleksi (zoomIn()/zoomOut() tanpa argumen) agar kompilasi
    // tetap aman walau Akun 3 belum/akan menambahkannya. Bila tidak ada, dipakai gestur cubit sintetis.
    private val zoomInMethod: Method? by lazy { findRendererMethod("zoomIn") }
    private val zoomOutMethod: Method? by lazy { findRendererMethod("zoomOut") }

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
            onZoomIn = {
                zoomCamera(true)
            }
            onZoomOut = {
                zoomCamera(false)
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

    private fun findRendererMethod(name: String): Method? = try {
        renderer.javaClass.getMethod(name)
    } catch (_: Throwable) {
        null
    }

    /** Satu langkah zoom halus. Aman dipanggil kapan saja (no-op sebelum renderer siap). */
    private fun zoomCamera(zoomIn: Boolean) {
        if (!::renderer.isInitialized || !::glSurfaceView.isInitialized) return
        val method = if (zoomIn) zoomInMethod else zoomOutMethod
        if (method != null) {
            try {
                method.invoke(renderer)
                return
            } catch (_: Throwable) {
                // lanjut ke fallback gestur cubit
            }
        }
        dispatchSyntheticPinch(zoomIn)
    }

    /**
     * Fallback: menyuntikkan gestur cubit 2 jari singkat ke GLSurfaceView (lewat jalur sentuhan renderer yang sama
     * dengan cubitan asli). zoomIn = jari merenggang, zoomOut = jari merapat.
     */
    private fun dispatchSyntheticPinch(zoomIn: Boolean) {
        val w = glSurfaceView.width.toFloat()
        val h = glSurfaceView.height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val near = w * 0.16f
        val far = near * 1.18f
        val startHalf = if (zoomIn) near else far
        val endHalf = if (zoomIn) far else near

        val props = arrayOf(
            MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_FINGER
            },
            MotionEvent.PointerProperties().apply {
                id = 1
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        )

        val downTime = SystemClock.uptimeMillis()

        fun send(action: Int, count: Int, half: Float, time: Long) {
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = cx - half
                    y = cy
                    pressure = 1f
                    size = 1f
                },
                MotionEvent.PointerCoords().apply {
                    x = cx + half
                    y = cy
                    pressure = 1f
                    size = 1f
                }
            )
            val ev = MotionEvent.obtain(
                downTime, time, action, count, props, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
            )
            try {
                glSurfaceView.dispatchTouchEvent(ev)
            } finally {
                ev.recycle()
            }
        }

        val pointerIndexShift = MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, startHalf, downTime)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl pointerIndexShift), 2, startHalf, downTime + 8L)
        val steps = 4
        for (s in 1..steps) {
            val half = startHalf + (endHalf - startHalf) * s / steps
            send(MotionEvent.ACTION_MOVE, 2, half, downTime + 8L + s * 8L)
        }
        send(MotionEvent.ACTION_POINTER_UP or (1 shl pointerIndexShift), 2, endHalf, downTime + 48L)
        send(MotionEvent.ACTION_UP, 1, endHalf, downTime + 56L)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::tutorialDialog.isInitialized && tutorialDialog.parent != null && tutorialDialog.handleBackPress()) {
            return
        }
        if (::hudOverlay.isInitialized && hudOverlay.handleBackPress()) {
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
