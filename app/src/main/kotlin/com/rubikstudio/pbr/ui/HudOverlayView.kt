package com.rubikstudio.pbr.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import com.rubikstudio.pbr.core.ControlMode
import com.rubikstudio.pbr.core.HudSnapshot
import com.rubikstudio.pbr.core.PuzzleCatalog
import com.rubikstudio.pbr.core.PuzzleType
import com.rubikstudio.pbr.engine.PuzzleController
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Overlay HUD glassmorphic ringkas di atas GLSurfaceView.
 *
 * Tata letak:
 *  - Baris 1 (atas): selector Rubik/Material + tombol Kamera, Audio, Bantuan.
 *  - Baris 2: telemetri (timer, gerak, TPS) + kontrol zoom halus [-] [+] tepat di bawah tombol kamera.
 *  - Dock bawah (1 baris): mode kontrol (360° / Keypad) + Acak, Hint, Undo, Reset.
 *
 * Seluruh area di luar tombol TIDAK dikonsumsi: ACTION_DOWN di area kosong mengembalikan false
 * sehingga FrameLayout induk meneruskan sentuhan ke GLSurfaceView (orbit 360° & cubit 2 jari).
 * Jari kedua (ACTION_POINTER_DOWN) tidak pernah dikonsumsi HUD kecuali jari pertama sedang menekan tombol HUD.
 */
class HudOverlayView @JvmOverloads constructor(
    context: Context,
    private val controller: PuzzleController,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onOpenTutorial: (() -> Unit)? = null
    var onToggleAudio: (() -> Unit)? = null
    var onResetCamera: (() -> Unit)? = null
    var onZoomIn: (() -> Unit)? = null
    var onZoomOut: (() -> Unit)? = null

    var isAudioEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private enum class HudButtonId {
        SELECTOR_PUZZLE,
        SELECTOR_FINISH,
        RESET_CAMERA,
        ZOOM_OUT,
        ZOOM_IN,
        TOGGLE_AUDIO,
        OPEN_TUTORIAL,
        MODE_SWIPE,
        MODE_KEYPAD,
        ACTION_SCRAMBLE,
        ACTION_HINT,
        ACTION_UNDO,
        ACTION_RESET
    }

    private data class HudButton(
        val id: HudButtonId,
        val rect: RectF
    )

    private companion object {
        const val ZOOM_REPEAT_DELAY_MS = 320L
        const val ZOOM_REPEAT_INTERVAL_MS = 85L
    }

    private val buttons = ArrayList<HudButton>()
    private var pressedButton: HudButtonId? = null
    private var zoomRepeatId: HudButtonId? = null

    private val topBarRect = RectF()
    private val telemetryRect = RectF()
    private val solvedBannerRect = RectF()
    private val modeSwitcherRect = RectF()
    private val modeThumbRect = RectF()

    private var safeTop = GlassTheme.dp(context, 24f)
    private var safeBottom = GlassTheme.dp(context, 14f)

    private var activeMode: ControlMode = ControlMode.SWIPE_360
    private var modeSlideFraction: Float = 0f // 0f = SWIPE_360, 1f = NOTATION_KEYPAD
    private var lastHud: HudSnapshot = controller.getHudSnapshot()

    // Pelacak perubahan: keypad hanya disinkronkan bila nilai di bawah benar-benar berubah.
    private var syncValid = false
    private var syncMoveCount = 0
    private var syncLastLabel: String? = null
    private var syncSolved = false
    private var syncCanUndo = false
    private var syncCanRedo = false
    private var syncType: PuzzleType? = null

    private val keypadView = NotationKeypadView(context, controller)
    private val selectorSheet = PuzzleSelectorSheet(context, controller)

    // Paints
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 14f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val finishBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.ACCENT_AMBER
        textSize = GlassTheme.sp(context, 10f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 14.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val metricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    private val solvedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.ACCENT_AMBER
        textSize = GlassTheme.sp(context, 12.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val segmentTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 11.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val quickBtnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val questionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.ACCENT_AMBER
        textSize = GlassTheme.sp(context, 16f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        style = Paint.Style.STROKE
        strokeWidth = GlassTheme.dp(context, 1.8f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        style = Paint.Style.FILL
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val tmpRect = RectF()
    private val iconPath = Path()

    private val zoomRepeatRunnable = object : Runnable {
        override fun run() {
            val id = zoomRepeatId ?: return
            fireZoom(id)
            postDelayed(this, ZOOM_REPEAT_INTERVAL_MS)
        }
    }

    private val frameTicker = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            val hud = controller.getHudSnapshot()
            lastHud = hud

            val targetSlide = if (activeMode == ControlMode.NOTATION_KEYPAD) 1f else 0f
            if (modeSlideFraction != targetSlide) {
                val step = 0.16f
                modeSlideFraction = if (targetSlide > modeSlideFraction) {
                    (modeSlideFraction + step).coerceAtMost(1f)
                } else {
                    (modeSlideFraction - step).coerceAtLeast(0f)
                }
                updateModeThumbRect()
            }

            syncKeypadIfChanged(hud)
            invalidate()
            postOnAnimation(this)
        }
    }

    init {
        setWillNotDraw(false)
        controller.setControlMode(activeMode)

        keypadView.visibility = View.GONE
        val keypadParams = LayoutParams(
            LayoutParams.MATCH_PARENT,
            GlassTheme.dp(context, 172f).toInt(),
            Gravity.BOTTOM
        )
        addView(keypadView, keypadParams)

        val sheetParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(selectorSheet, sheetParams)
    }

    private fun dp(value: Float): Float = GlassTheme.dp(context, value)

    /** Menutup selector bila sedang terbuka. Mengembalikan true jika back sudah ditangani. */
    fun handleBackPress(): Boolean {
        if (selectorSheet.isShowing) {
            selectorSheet.hide()
            return true
        }
        return false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
        postOnAnimation(frameTicker)
    }

    override fun onDetachedFromWindow() {
        stopZoomRepeat()
        removeCallbacks(frameTicker)
        super.onDetachedFromWindow()
    }

    @Suppress("DEPRECATION")
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val topInset: Float
        val bottomInset: Float
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            topInset = sys.top.toFloat()
            bottomInset = sys.bottom.toFloat()
        } else {
            topInset = insets.systemWindowInsetTop.toFloat()
            bottomInset = insets.systemWindowInsetBottom.toFloat()
        }
        safeTop = max(dp(10f), topInset + dp(6f))
        safeBottom = max(dp(10f), bottomInset + dp(8f))
        rebuildHudLayout()
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildHudLayout()
    }

    private fun rebuildHudLayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val sidePad = dp(12f)
        val gap = dp(6f)
        buttons.clear()

        // 1. BARIS ATAS: selector + ikon kamera/audio/bantuan
        val topBarH = dp(44f)
        val iconBtnSize = dp(34f)
        val rightIconsWidth = iconBtnSize * 3f + gap * 2f
        val selectorRight = w - sidePad - rightIconsWidth - gap

        topBarRect.set(sidePad, safeTop, max(sidePad + 120f, selectorRight), safeTop + topBarH)
        buttons.add(HudButton(HudButtonId.SELECTOR_PUZZLE, RectF(topBarRect.left, topBarRect.top, topBarRect.right, topBarRect.centerY() + 2f)))
        buttons.add(HudButton(HudButtonId.SELECTOR_FINISH, RectF(topBarRect.left, topBarRect.centerY() + 2f, topBarRect.right, topBarRect.bottom)))

        val iconTop = safeTop + (topBarH - iconBtnSize) * 0.5f
        val tutLeft = w - sidePad - iconBtnSize
        val audLeft = tutLeft - gap - iconBtnSize
        val camLeft = audLeft - gap - iconBtnSize
        buttons.add(HudButton(HudButtonId.RESET_CAMERA, RectF(camLeft, iconTop, camLeft + iconBtnSize, iconTop + iconBtnSize)))
        buttons.add(HudButton(HudButtonId.TOGGLE_AUDIO, RectF(audLeft, iconTop, audLeft + iconBtnSize, iconTop + iconBtnSize)))
        buttons.add(HudButton(HudButtonId.OPEN_TUTORIAL, RectF(tutLeft, iconTop, tutLeft + iconBtnSize, iconTop + iconBtnSize)))

        // 2. BARIS KEDUA: telemetri (kiri) + zoom [-][+] tepat di bawah tombol kamera (kanan)
        val rowTop = topBarRect.bottom + gap
        val rowH = dp(30f)
        val zoomBtnW = (rightIconsWidth - gap) * 0.5f
        val zoomLeft = camLeft
        telemetryRect.set(sidePad, rowTop, max(sidePad + 80f, zoomLeft - gap), rowTop + rowH)
        buttons.add(HudButton(HudButtonId.ZOOM_OUT, RectF(zoomLeft, rowTop, zoomLeft + zoomBtnW, rowTop + rowH)))
        buttons.add(HudButton(HudButtonId.ZOOM_IN, RectF(zoomLeft + zoomBtnW + gap, rowTop, zoomLeft + zoomBtnW * 2f + gap, rowTop + rowH)))

        // Banner selesai (hanya tampil saat solved)
        val bannerTop = telemetryRect.bottom + gap
        val bannerH = dp(28f)
        solvedBannerRect.set(sidePad + dp(16f), bannerTop, w - sidePad - dp(16f), bannerTop + bannerH)

        // 3. DOCK BAWAH: satu baris (mode + 4 aksi) + keypad (opsional)
        val keypadH = dp(172f)
        val lp = keypadView.layoutParams as LayoutParams
        lp.height = keypadH.toInt()
        lp.leftMargin = sidePad.toInt()
        lp.rightMargin = sidePad.toInt()
        lp.bottomMargin = safeBottom.toInt()
        keypadView.layoutParams = lp

        val dockBottom = if (activeMode == ControlMode.NOTATION_KEYPAD) {
            h - safeBottom - keypadH - dp(6f)
        } else {
            h - safeBottom
        }
        val dockH = dp(38f)
        val dockTop = dockBottom - dockH

        val modeW = min(dp(128f), w * 0.36f)
        modeSwitcherRect.set(sidePad, dockTop, sidePad + modeW, dockBottom)
        buttons.add(HudButton(HudButtonId.MODE_SWIPE, RectF(modeSwitcherRect.left, modeSwitcherRect.top, modeSwitcherRect.centerX(), modeSwitcherRect.bottom)))
        buttons.add(HudButton(HudButtonId.MODE_KEYPAD, RectF(modeSwitcherRect.centerX(), modeSwitcherRect.top, modeSwitcherRect.right, modeSwitcherRect.bottom)))
        updateModeThumbRect()

        val quickLeft = modeSwitcherRect.right + gap
        val quickW = (w - sidePad - quickLeft - gap * 3f) / 4f
        val quickIds = listOf(
            HudButtonId.ACTION_SCRAMBLE,
            HudButtonId.ACTION_HINT,
            HudButtonId.ACTION_UNDO,
            HudButtonId.ACTION_RESET
        )
        for (i in quickIds.indices) {
            val l = quickLeft + i * (quickW + gap)
            buttons.add(HudButton(quickIds[i], RectF(l, dockTop, l + quickW, dockBottom)))
        }
    }

    private fun updateModeThumbRect() {
        val inset = dp(3f)
        val halfW = (modeSwitcherRect.width() - inset * 2f) * 0.5f
        val left = modeSwitcherRect.left + inset + halfW * modeSlideFraction
        modeThumbRect.set(left, modeSwitcherRect.top + inset, left + halfW, modeSwitcherRect.bottom - inset)
    }

    override fun dispatchDraw(canvas: Canvas) {
        drawHudChrome(canvas)
        super.dispatchDraw(canvas)
    }

    private fun centeredBaseline(centerY: Float, paint: Paint): Float =
        centerY - (paint.descent() + paint.ascent()) * 0.5f

    /** Menggambar teks; bila lebih lebar dari [maxW], ukuran teks dikecilkan sementara agar muat. */
    private fun drawTextFit(canvas: Canvas, text: String, x: Float, baselineY: Float, maxW: Float, paint: Paint) {
        val base = paint.textSize
        val measured = paint.measureText(text)
        if (maxW > 0f && measured > maxW) {
            paint.textSize = base * (maxW / measured)
        }
        canvas.drawText(text, x, baselineY, paint)
        paint.textSize = base
    }

    private fun drawHudChrome(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val snap = lastHud

        // --- TOP BAR: selector Rubik & Material ---
        val topPressed = pressedButton == HudButtonId.SELECTOR_PUZZLE || pressedButton == HudButtonId.SELECTOR_FINISH
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = topBarRect,
            cornerRadius = dp(14f),
            accentColor = GlassTheme.ACCENT_CYAN,
            isPressed = topPressed,
            elevated = true
        )

        val pad = dp(12f)
        val textMaxW = topBarRect.width() - pad * 2f
        drawTextFit(
            canvas,
            "${snap.activePuzzleType.displayName}  ▾",
            topBarRect.left + pad,
            topBarRect.top + dp(18f),
            textMaxW,
            titlePaint
        )

        dotPaint.color = GlassTheme.ACCENT_AMBER
        val dotY = topBarRect.bottom - dp(9f)
        canvas.drawCircle(topBarRect.left + pad + dp(3f), dotY - dp(3.5f), dp(3f), dotPaint)
        drawTextFit(
            canvas,
            "PBR: ${snap.finish.displayName}",
            topBarRect.left + pad + dp(12f),
            dotY,
            textMaxW - dp(12f),
            finishBadgePaint
        )

        // --- IKON KANAN ATAS + ZOOM ---
        drawIconButton(canvas, HudButtonId.RESET_CAMERA)
        drawIconButton(canvas, HudButtonId.TOGGLE_AUDIO)
        drawIconButton(canvas, HudButtonId.OPEN_TUTORIAL)
        drawIconButton(canvas, HudButtonId.ZOOM_OUT)
        drawIconButton(canvas, HudButtonId.ZOOM_IN)

        // --- TELEMETRY PILL ---
        val solvedNow = snap.isSolved && snap.moveCount > 0
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = telemetryRect,
            cornerRadius = telemetryRect.height() * 0.5f,
            accentColor = if (solvedNow) GlassTheme.ACCENT_EMERALD else null,
            elevated = true
        )

        val teleCy = centeredBaseline(telemetryRect.centerY(), timerPaint)
        val timerText = if (snap.isInspecting) {
            timerPaint.color = GlassTheme.ACCENT_AMBER
            "INSPEKSI ${snap.inspectionRemainingSec}s"
        } else {
            timerPaint.color = if (solvedNow) GlassTheme.ACCENT_EMERALD else GlassTheme.TEXT_PRIMARY
            GlassTheme.formatTimer(snap.elapsedMs)
        }
        val inPad = dp(12f)
        canvas.drawText(timerText, telemetryRect.left + inPad, teleCy, timerPaint)

        val tps = if (snap.elapsedMs > 100L && snap.moveCount > 0) {
            snap.moveCount / (snap.elapsedMs / 1000.0)
        } else {
            0.0
        }
        val fullMetrics = String.format(Locale.US, "%d gerak • %.1f TPS", snap.moveCount, tps)
        val shortMetrics = String.format(Locale.US, "%d gerak", snap.moveCount)
        val metricAvail = telemetryRect.width() - inPad * 2f - timerPaint.measureText(timerText) - dp(8f)
        val metricsText = if (metricPaint.measureText(fullMetrics) <= metricAvail) fullMetrics else shortMetrics
        val metCy = centeredBaseline(telemetryRect.centerY(), metricPaint)
        drawTextFit(canvas, metricsText, telemetryRect.right - inPad, metCy, max(0f, metricAvail), metricPaint)

        // --- SOLVED BANNER ---
        if (solvedNow) {
            GlassTheme.drawGlassPanel(
                canvas = canvas,
                rect = solvedBannerRect,
                cornerRadius = solvedBannerRect.height() * 0.5f,
                accentColor = GlassTheme.ACCENT_AMBER,
                isPressed = true,
                elevated = true
            )
            val banY = centeredBaseline(solvedBannerRect.centerY(), solvedPaint)
            drawTextFit(
                canvas,
                "★ SELESAI • ${GlassTheme.formatTimer(snap.elapsedMs)} • ${snap.moveCount} gerak ★",
                solvedBannerRect.centerX(),
                banY,
                solvedBannerRect.width() - dp(20f),
                solvedPaint
            )
        }

        // --- MODE SWITCHER ---
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = modeSwitcherRect,
            cornerRadius = modeSwitcherRect.height() * 0.5f,
            deepSurface = true,
            elevated = true
        )
        val activeAccent = if (activeMode == ControlMode.SWIPE_360) GlassTheme.ACCENT_CYAN else GlassTheme.ACCENT_AMBER
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = modeThumbRect,
            cornerRadius = modeThumbRect.height() * 0.5f,
            accentColor = activeAccent,
            isPressed = true
        )

        val segY = centeredBaseline(modeSwitcherRect.centerY(), segmentTextPaint)
        val segMaxW = modeSwitcherRect.width() * 0.5f - dp(10f)
        segmentTextPaint.color = if (activeMode == ControlMode.SWIPE_360) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_SECONDARY
        drawTextFit(canvas, "360°", modeSwitcherRect.left + modeSwitcherRect.width() * 0.25f, segY, segMaxW, segmentTextPaint)

        segmentTextPaint.color = if (activeMode == ControlMode.NOTATION_KEYPAD) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_SECONDARY
        drawTextFit(canvas, "Keypad", modeSwitcherRect.left + modeSwitcherRect.width() * 0.75f, segY, segMaxW, segmentTextPaint)

        // --- QUICK ACTION ROW ---
        drawQuickAction(canvas, HudButtonId.ACTION_SCRAMBLE, "Acak", GlassTheme.ACCENT_CYAN, enabled = true)
        drawQuickAction(canvas, HudButtonId.ACTION_HINT, "Hint", GlassTheme.ACCENT_AMBER, enabled = true)
        drawQuickAction(canvas, HudButtonId.ACTION_UNDO, "Undo", GlassTheme.ACCENT_EMERALD, enabled = snap.canUndo)
        drawQuickAction(canvas, HudButtonId.ACTION_RESET, "Reset", GlassTheme.ACCENT_CORAL, enabled = true)
    }

    private fun drawIconButton(canvas: Canvas, id: HudButtonId) {
        val btn = buttons.firstOrNull { it.id == id } ?: return
        val isPressed = pressedButton == id
        val accent = when (id) {
            HudButtonId.TOGGLE_AUDIO -> if (isAudioEnabled) GlassTheme.ACCENT_EMERALD else GlassTheme.ACCENT_CORAL
            HudButtonId.OPEN_TUTORIAL -> GlassTheme.ACCENT_AMBER
            HudButtonId.ZOOM_IN, HudButtonId.ZOOM_OUT -> if (isPressed) GlassTheme.ACCENT_CYAN else null
            else -> null
        }
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = btn.rect,
            cornerRadius = dp(12f),
            accentColor = accent,
            isPressed = isPressed,
            elevated = true
        )

        val cx = btn.rect.centerX()
        val cy = btn.rect.centerY()
        val r = dp(7.5f)
        iconPaint.color = GlassTheme.TEXT_PRIMARY

        when (id) {
            HudButtonId.RESET_CAMERA -> {
                // Ikon orbit kamera 360°
                tmpRect.set(cx - r, cy - r * 0.7f, cx + r, cy + r * 0.7f)
                canvas.drawArc(tmpRect, 25f, 300f, false, iconPaint)
                canvas.drawLine(cx + r * 0.6f, cy - r * 0.55f, cx + r * 0.95f, cy - r * 0.15f, iconPaint)
                canvas.drawLine(cx + r * 0.6f, cy - r * 0.55f, cx + r * 0.25f, cy - r * 0.2f, iconPaint)
            }

            HudButtonId.ZOOM_OUT -> {
                canvas.drawLine(cx - r * 0.8f, cy, cx + r * 0.8f, cy, iconPaint)
            }

            HudButtonId.ZOOM_IN -> {
                canvas.drawLine(cx - r * 0.8f, cy, cx + r * 0.8f, cy, iconPaint)
                canvas.drawLine(cx, cy - r * 0.8f, cx, cy + r * 0.8f, iconPaint)
            }

            HudButtonId.TOGGLE_AUDIO -> {
                // Ikon speaker + gelombang atau silang mute
                iconPath.reset()
                iconPath.moveTo(cx - r * 0.75f, cy - r * 0.3f)
                iconPath.lineTo(cx - r * 0.35f, cy - r * 0.3f)
                iconPath.lineTo(cx + r * 0.1f, cy - r * 0.72f)
                iconPath.lineTo(cx + r * 0.1f, cy + r * 0.72f)
                iconPath.lineTo(cx - r * 0.35f, cy + r * 0.3f)
                iconPath.lineTo(cx - r * 0.75f, cy + r * 0.3f)
                iconPath.close()
                iconFillPaint.color = if (isAudioEnabled) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_MUTED
                canvas.drawPath(iconPath, iconFillPaint)

                if (isAudioEnabled) {
                    tmpRect.set(cx - r * 0.15f, cy - r * 0.45f, cx + r * 0.55f, cy + r * 0.45f)
                    canvas.drawArc(tmpRect, -45f, 90f, false, iconPaint)
                } else {
                    iconPaint.color = GlassTheme.ACCENT_CORAL
                    canvas.drawLine(cx + r * 0.3f, cy - r * 0.35f, cx + r * 0.85f, cy + r * 0.35f, iconPaint)
                    canvas.drawLine(cx + r * 0.85f, cy - r * 0.35f, cx + r * 0.3f, cy + r * 0.35f, iconPaint)
                }
            }

            HudButtonId.OPEN_TUTORIAL -> {
                val qy = centeredBaseline(cy, questionPaint)
                canvas.drawText("?", cx, qy, questionPaint)
            }

            else -> Unit
        }
    }

    private fun drawQuickAction(
        canvas: Canvas,
        id: HudButtonId,
        label: String,
        accent: Int,
        enabled: Boolean
    ) {
        val btn = buttons.firstOrNull { it.id == id } ?: return
        val isPressed = enabled && pressedButton == id
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = btn.rect,
            cornerRadius = dp(11f),
            accentColor = if (enabled) GlassTheme.withAlpha(accent, 0.72f) else null,
            isPressed = isPressed,
            elevated = true
        )
        quickBtnTextPaint.color = if (enabled) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_MUTED
        val ty = centeredBaseline(btn.rect.centerY(), quickBtnTextPaint)
        drawTextFit(canvas, label, btn.rect.centerX(), ty, btn.rect.width() - dp(6f), quickBtnTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTestButton(x, y)
                if (hit != null) {
                    pressedButton = hit.id
                    if (hit.id == HudButtonId.ZOOM_IN || hit.id == HudButtonId.ZOOM_OUT) {
                        startZoomRepeat(hit.id)
                    }
                    invalidate()
                    return true
                }
                // Area kosong / viewport 3D: kembalikan false agar diteruskan ke GLSurfaceView.
                return false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // Jari kedua hanya dikonsumsi bila jari pertama sedang menekan tombol HUD.
                // Selain itu false -> pinch zoom tetap sampai ke renderer.
                return pressedButton != null
            }

            MotionEvent.ACTION_MOVE -> {
                if (pressedButton != null) {
                    val current = hitTestButton(x, y)
                    if (current?.id != pressedButton) {
                        pressedButton = null
                        stopZoomRepeat()
                        invalidate()
                    }
                    return true
                }
                return false
            }

            MotionEvent.ACTION_UP -> {
                val active = pressedButton
                pressedButton = null
                stopZoomRepeat()
                invalidate()
                if (active != null) {
                    val isZoom = active == HudButtonId.ZOOM_IN || active == HudButtonId.ZOOM_OUT
                    if (!isZoom && hitTestButton(x, y)?.id == active) {
                        handleButtonClick(active)
                    }
                    return true
                }
                return false
            }

            MotionEvent.ACTION_CANCEL -> {
                stopZoomRepeat()
                if (pressedButton != null) {
                    pressedButton = null
                    invalidate()
                    return true
                }
                return false
            }
        }
        return false
    }

    private fun hitTestButton(x: Float, y: Float): HudButton? =
        buttons.firstOrNull { it.rect.contains(x, y) }

    private fun fireZoom(id: HudButtonId) {
        when (id) {
            HudButtonId.ZOOM_IN -> onZoomIn?.invoke()
            HudButtonId.ZOOM_OUT -> onZoomOut?.invoke()
            else -> Unit
        }
    }

    private fun startZoomRepeat(id: HudButtonId) {
        stopZoomRepeat()
        zoomRepeatId = id
        fireZoom(id)
        postDelayed(zoomRepeatRunnable, ZOOM_REPEAT_DELAY_MS)
    }

    private fun stopZoomRepeat() {
        zoomRepeatId = null
        removeCallbacks(zoomRepeatRunnable)
    }

    private fun handleButtonClick(id: HudButtonId) {
        when (id) {
            HudButtonId.SELECTOR_PUZZLE -> selectorSheet.show(initialTab = 0)
            HudButtonId.SELECTOR_FINISH -> selectorSheet.show(initialTab = 1)
            HudButtonId.RESET_CAMERA -> onResetCamera?.invoke()
            HudButtonId.TOGGLE_AUDIO -> onToggleAudio?.invoke()
            HudButtonId.OPEN_TUTORIAL -> onOpenTutorial?.invoke()

            // Zoom ditangani di ACTION_DOWN (tekan-tahan = zoom berulang)
            HudButtonId.ZOOM_IN, HudButtonId.ZOOM_OUT -> Unit

            HudButtonId.MODE_SWIPE -> setControlMode(ControlMode.SWIPE_360)
            HudButtonId.MODE_KEYPAD -> setControlMode(ControlMode.NOTATION_KEYPAD)

            HudButtonId.ACTION_SCRAMBLE -> controller.scramble(PuzzleCatalog.recommendedScrambleSteps(lastHud.activePuzzleType))
            HudButtonId.ACTION_HINT -> controller.triggerHintStep()
            HudButtonId.ACTION_UNDO -> if (lastHud.canUndo) controller.undo()
            HudButtonId.ACTION_RESET -> controller.resetSolved()
        }
    }

    /** Sinkronkan keypad hanya saat moveCount, lastMoveLabel, isSolved, undo/redo, atau puzzle aktif berubah. */
    private fun syncKeypadIfChanged(hud: HudSnapshot) {
        val changed = !syncValid ||
            hud.moveCount != syncMoveCount ||
            hud.lastMoveLabel != syncLastLabel ||
            hud.isSolved != syncSolved ||
            hud.canUndo != syncCanUndo ||
            hud.canRedo != syncCanRedo ||
            hud.activePuzzleType != syncType
        if (!changed) return
        syncValid = true
        syncMoveCount = hud.moveCount
        syncLastLabel = hud.lastMoveLabel
        syncSolved = hud.isSolved
        syncCanUndo = hud.canUndo
        syncCanRedo = hud.canRedo
        syncType = hud.activePuzzleType
        if (activeMode == ControlMode.NOTATION_KEYPAD && keypadView.visibility == View.VISIBLE) {
            keypadView.syncWithSnapshot(controller.getSnapshot())
        }
    }

    private fun setControlMode(mode: ControlMode) {
        if (activeMode == mode) return
        activeMode = mode
        controller.setControlMode(mode)
        if (mode == ControlMode.NOTATION_KEYPAD) {
            keypadView.syncWithSnapshot(controller.getSnapshot())
            keypadView.visibility = View.VISIBLE
        } else {
            keypadView.visibility = View.GONE
        }
        rebuildHudLayout()
        invalidate()
    }
}
