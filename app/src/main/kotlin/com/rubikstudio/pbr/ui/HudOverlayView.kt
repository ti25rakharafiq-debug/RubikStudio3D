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
import com.rubikstudio.pbr.core.PuzzleStateSnapshot
import com.rubikstudio.pbr.engine.PuzzleController
import java.util.Locale
import kotlin.math.max

/**
 * Overlay HUD glassmorphic penuh di atas GLSurfaceView.
 * Sentuhan pada area kosong otomatis diteruskan (return false) ke kanvas 3D di bawahnya.
 */
class HudOverlayView @JvmOverloads constructor(
    context: Context,
    private val controller: PuzzleController,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var onOpenTutorial: (() -> Unit)? = null
    var onToggleAudio: (() -> Unit)? = null
    var onResetCamera: (() -> Unit)? = null

    var isAudioEnabled: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private enum class HudButtonId {
        SELECTOR_PUZZLE,
        SELECTOR_FINISH,
        RESET_CAMERA,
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

    private val buttons = ArrayList<HudButton>()
    private var pressedButton: HudButtonId? = null

    private val topBarRect = RectF()
    private val telemetryRect = RectF()
    private val solvedBannerRect = RectF()
    private val modeSwitcherRect = RectF()
    private val modeThumbRect = RectF()

    private var safeTop = GlassTheme.dp(context, 28f)
    private var safeBottom = GlassTheme.dp(context, 16f)

    private var activeMode: ControlMode = ControlMode.SWIPE_360
    private var modeSlideFraction: Float = 0f // 0f = SWIPE_360, 1f = NOTATION_KEYPAD
    private var lastSnapshot: PuzzleStateSnapshot = controller.getSnapshot()

    private val keypadView = NotationKeypadView(context, controller)
    private val selectorSheet = PuzzleSelectorSheet(context, controller)

    // Paints
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 14.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val finishBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.ACCENT_CYAN
        textSize = GlassTheme.sp(context, 10.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 15.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val metricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 11.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val solvedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.ACCENT_AMBER
        textSize = GlassTheme.sp(context, 13.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val segmentTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 12f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val quickBtnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 11.5f)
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

    private val frameTicker = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow) return
            lastSnapshot = controller.getSnapshot()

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

            if (activeMode == ControlMode.NOTATION_KEYPAD && keypadView.visibility == View.VISIBLE) {
                keypadView.syncWithSnapshot(lastSnapshot)
            }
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
            GlassTheme.dp(context, 198f).toInt(),
            Gravity.BOTTOM
        )
        addView(keypadView, keypadParams)

        val sheetParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(selectorSheet, sheetParams)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestApplyInsets()
        postOnAnimation(frameTicker)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTicker)
        super.onDetachedFromWindow()
    }

    @Suppress("DEPRECATION")
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val sys = insets.getInsets(WindowInsets.Type.systemBars())
            safeTop = max(GlassTheme.dp(context, 14f), sys.top.toFloat() + GlassTheme.dp(context, 8f))
            safeBottom = max(GlassTheme.dp(context, 12f), sys.bottom.toFloat() + GlassTheme.dp(context, 10f))
        } else {
            safeTop = max(GlassTheme.dp(context, 14f), insets.systemWindowInsetTop.toFloat() + GlassTheme.dp(context, 8f))
            safeBottom = max(GlassTheme.dp(context, 12f), insets.systemWindowInsetBottom.toFloat() + GlassTheme.dp(context, 10f))
        }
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

        val sidePad = GlassTheme.dp(context, 14f)
        val gap = GlassTheme.dp(context, 8f)
        buttons.clear()

        // 1. TOP BAR GLASS
        val topBarH = GlassTheme.dp(context, 52f)
        val iconBtnSize = GlassTheme.dp(context, 38f)
        val rightIconsWidth = iconBtnSize * 3f + gap * 2f
        val selectorRight = w - sidePad - rightIconsWidth - gap

        topBarRect.set(sidePad, safeTop, max(sidePad + 120f, selectorRight), safeTop + topBarH)
        // Bagi dua zona klik di topBarRect: nama Rubik (atas) & badge Material PBR (bawah)
        buttons.add(HudButton(HudButtonId.SELECTOR_PUZZLE, RectF(topBarRect.left, topBarRect.top, topBarRect.right, topBarRect.centerY() + 2f)))
        buttons.add(HudButton(HudButtonId.SELECTOR_FINISH, RectF(topBarRect.left, topBarRect.centerY() + 2f, topBarRect.right, topBarRect.bottom)))

        val iconTop = safeTop + (topBarH - iconBtnSize) * 0.5f
        val tutLeft = w - sidePad - iconBtnSize
        val audLeft = tutLeft - gap - iconBtnSize
        val camLeft = audLeft - gap - iconBtnSize
        buttons.add(HudButton(HudButtonId.RESET_CAMERA, RectF(camLeft, iconTop, camLeft + iconBtnSize, iconTop + iconBtnSize)))
        buttons.add(HudButton(HudButtonId.TOGGLE_AUDIO, RectF(audLeft, iconTop, audLeft + iconBtnSize, iconTop + iconBtnSize)))
        buttons.add(HudButton(HudButtonId.OPEN_TUTORIAL, RectF(tutLeft, iconTop, tutLeft + iconBtnSize, iconTop + iconBtnSize)))

        // 2. TELEMETRY PILL & SOLVED BANNER
        val teleTop = topBarRect.bottom + GlassTheme.dp(context, 8f)
        val teleH = GlassTheme.dp(context, 36f)
        telemetryRect.set(sidePad, teleTop, w - sidePad, teleTop + teleH)

        val bannerTop = telemetryRect.bottom + GlassTheme.dp(context, 8f)
        val bannerH = GlassTheme.dp(context, 36f)
        solvedBannerRect.set(sidePad + GlassTheme.dp(context, 18f), bannerTop, w - sidePad - GlassTheme.dp(context, 18f), bannerTop + bannerH)

        // 3. BOTTOM CONTROLS (Mode Switcher + Quick Action Bar + Keypad Space)
        val keypadH = GlassTheme.dp(context, 198f)
        val lp = keypadView.layoutParams as LayoutParams
        lp.height = keypadH.toInt()
        lp.leftMargin = sidePad.toInt()
        lp.rightMargin = sidePad.toInt()
        lp.bottomMargin = safeBottom.toInt()
        keypadView.layoutParams = lp

        val bottomDockAnchor = if (activeMode == ControlMode.NOTATION_KEYPAD) {
            h - safeBottom - keypadH - GlassTheme.dp(context, 8f)
        } else {
            h - safeBottom
        }

        val quickH = GlassTheme.dp(context, 38f)
        val quickTop = bottomDockAnchor - quickH
        val quickW = (w - sidePad * 2f - gap * 3f) / 4f
        val quickIds = listOf(
            HudButtonId.ACTION_SCRAMBLE,
            HudButtonId.ACTION_HINT,
            HudButtonId.ACTION_UNDO,
            HudButtonId.ACTION_RESET
        )
        for (i in quickIds.indices) {
            val l = sidePad + i * (quickW + gap)
            buttons.add(HudButton(quickIds[i], RectF(l, quickTop, l + quickW, quickTop + quickH)))
        }

        val modeH = GlassTheme.dp(context, 40f)
        val modeTop = quickTop - gap - modeH
        modeSwitcherRect.set(sidePad, modeTop, w - sidePad, modeTop + modeH)
        buttons.add(HudButton(HudButtonId.MODE_SWIPE, RectF(modeSwitcherRect.left, modeSwitcherRect.top, modeSwitcherRect.centerX(), modeSwitcherRect.bottom)))
        buttons.add(HudButton(HudButtonId.MODE_KEYPAD, RectF(modeSwitcherRect.centerX(), modeSwitcherRect.top, modeSwitcherRect.right, modeSwitcherRect.bottom)))
        updateModeThumbRect()
    }

    private fun updateModeThumbRect() {
        val inset = GlassTheme.dp(context, 4f)
        val halfW = (modeSwitcherRect.width() - inset * 2f) * 0.5f
        val left = modeSwitcherRect.left + inset + halfW * modeSlideFraction
        modeThumbRect.set(left, modeSwitcherRect.top + inset, left + halfW, modeSwitcherRect.bottom - inset)
    }

    override fun dispatchDraw(canvas: Canvas) {
        drawHudChrome(canvas)
        super.dispatchDraw(canvas)
    }

    private fun drawHudChrome(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val snap = lastSnapshot

        // --- TOP BAR: Selector Rubik & Material ---
        val topPressed = pressedButton == HudButtonId.SELECTOR_PUZZLE || pressedButton == HudButtonId.SELECTOR_FINISH
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = topBarRect,
            cornerRadius = GlassTheme.dp(context, 15f),
            accentColor = GlassTheme.ACCENT_CYAN,
            isPressed = topPressed,
            elevated = true
        )

        val pad = GlassTheme.dp(context, 12f)
        val titleY = topBarRect.top + GlassTheme.dp(context, 21f)
        canvas.drawText("${snap.puzzleType.displayName}  ▾", topBarRect.left + pad, titleY, titlePaint)

        dotPaint.color = GlassTheme.ACCENT_AMBER
        val dotY = topBarRect.bottom - GlassTheme.dp(context, 12f)
        canvas.drawCircle(topBarRect.left + pad + 4f, dotY - 3f, GlassTheme.dp(context, 3.5f), dotPaint)
        finishBadgePaint.color = GlassTheme.ACCENT_AMBER
        canvas.drawText("PBR: ${snap.finish.displayName}", topBarRect.left + pad + GlassTheme.dp(context, 13f), dotY, finishBadgePaint)

        // --- TOP RIGHT ICON BUTTONS ---
        drawIconButton(canvas, HudButtonId.RESET_CAMERA)
        drawIconButton(canvas, HudButtonId.TOGGLE_AUDIO)
        drawIconButton(canvas, HudButtonId.OPEN_TUTORIAL)

        // --- TELEMETRY PILL ---
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = telemetryRect,
            cornerRadius = telemetryRect.height() * 0.5f,
            accentColor = if (snap.isSolved && snap.moveCount > 0) GlassTheme.ACCENT_EMERALD else null,
            elevated = true
        )

        val teleCy = telemetryRect.centerY() - (timerPaint.descent() + timerPaint.ascent()) * 0.5f
        val timerText = if (snap.isInspecting) {
            timerPaint.color = GlassTheme.ACCENT_AMBER
            "INSPEKSI ${snap.inspectionRemainingSec}s"
        } else {
            timerPaint.color = if (snap.isSolved && snap.moveCount > 0) GlassTheme.ACCENT_EMERALD else GlassTheme.TEXT_PRIMARY
            GlassTheme.formatTimer(snap.elapsedMillis)
        }
        canvas.drawText(timerText, telemetryRect.left + GlassTheme.dp(context, 14f), teleCy, timerPaint)

        val tps = if (snap.elapsedMillis > 100L && snap.moveCount > 0) {
            snap.moveCount / (snap.elapsedMillis / 1000.0)
        } else {
            0.0
        }
        metricPaint.textAlign = Paint.Align.RIGHT
        val rightMetrics = String.format(Locale.US, "%d Gerak  •  %.1f TPS", snap.moveCount, tps)
        val metCy = telemetryRect.centerY() - (metricPaint.descent() + metricPaint.ascent()) * 0.5f
        canvas.drawText(rightMetrics, telemetryRect.right - GlassTheme.dp(context, 14f), metCy, metricPaint)

        // --- SOLVED CELEBRATION BANNER ---
        if (snap.isSolved && snap.moveCount > 0) {
            GlassTheme.drawGlassPanel(
                canvas = canvas,
                rect = solvedBannerRect,
                cornerRadius = solvedBannerRect.height() * 0.5f,
                accentColor = GlassTheme.ACCENT_AMBER,
                isPressed = true,
                elevated = true
            )
            val banY = solvedBannerRect.centerY() - (solvedPaint.descent() + solvedPaint.ascent()) * 0.5f
            canvas.drawText(
                "★ RUBIK SELESAI • ${GlassTheme.formatTimer(snap.elapsedMillis)} (${snap.moveCount} Gerak) ★",
                solvedBannerRect.centerX(),
                banY,
                solvedPaint
            )
        }

        // --- MODE SWITCHER SEGMENTED PILL ---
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

        val segY = modeSwitcherRect.centerY() - (segmentTextPaint.descent() + segmentTextPaint.ascent()) * 0.5f
        segmentTextPaint.color = if (activeMode == ControlMode.SWIPE_360) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_SECONDARY
        canvas.drawText("360° Swipe", modeSwitcherRect.left + modeSwitcherRect.width() * 0.25f, segY, segmentTextPaint)

        segmentTextPaint.color = if (activeMode == ControlMode.NOTATION_KEYPAD) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_SECONDARY
        canvas.drawText("Keypad Notasi", modeSwitcherRect.left + modeSwitcherRect.width() * 0.75f, segY, segmentTextPaint)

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
            else -> null
        }
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = btn.rect,
            cornerRadius = GlassTheme.dp(context, 12f),
            accentColor = accent,
            isPressed = isPressed,
            elevated = true
        )

        val cx = btn.rect.centerX()
        val cy = btn.rect.centerY()
        val r = GlassTheme.dp(context, 7.5f)
        iconPaint.color = GlassTheme.TEXT_PRIMARY

        when (id) {
            HudButtonId.RESET_CAMERA -> {
                // Ikon orbit kamera 360°
                tmpRect.set(cx - r, cy - r * 0.7f, cx + r, cy + r * 0.7f)
                canvas.drawArc(tmpRect, 25f, 300f, false, iconPaint)
                canvas.drawLine(cx + r * 0.6f, cy - r * 0.55f, cx + r * 0.95f, cy - r * 0.15f, iconPaint)
                canvas.drawLine(cx + r * 0.6f, cy - r * 0.55f, cx + r * 0.25f, cy - r * 0.2f, iconPaint)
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
                val qPaint = Paint(titlePaint).apply {
                    color = GlassTheme.ACCENT_AMBER
                    textAlign = Paint.Align.CENTER
                    textSize = GlassTheme.sp(context, 16f)
                }
                val qy = cy - (qPaint.descent() + qPaint.ascent()) * 0.5f
                canvas.drawText("?", cx, qy, qPaint)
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
            cornerRadius = GlassTheme.dp(context, 11f),
            accentColor = if (enabled) GlassTheme.withAlpha(accent, 0.72f) else null,
            isPressed = isPressed,
            elevated = true
        )
        quickBtnTextPaint.color = if (enabled) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_MUTED
        val ty = btn.rect.centerY() - (quickBtnTextPaint.descent() + quickBtnTextPaint.ascent()) * 0.5f
        canvas.drawText(label, btn.rect.centerX(), ty, quickBtnTextPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hit = hitTestButton(x, y)
                if (hit != null) {
                    pressedButton = hit.id
                    invalidate()
                    return true
                }
                // Kembalikan false agar sentuhan di area 3D diteruskan ke GLSurfaceView
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (pressedButton != null) {
                    val current = hitTestButton(x, y)
                    if (current?.id != pressedButton) {
                        pressedButton = null
                        invalidate()
                    }
                    return true
                }
                return false
            }

            MotionEvent.ACTION_UP -> {
                val active = pressedButton
                pressedButton = null
                invalidate()
                if (active != null && hitTestButton(x, y)?.id == active) {
                    handleButtonClick(active)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_CANCEL -> {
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

    private fun handleButtonClick(id: HudButtonId) {
        when (id) {
            HudButtonId.SELECTOR_PUZZLE -> selectorSheet.show(initialTab = 0)
            HudButtonId.SELECTOR_FINISH -> selectorSheet.show(initialTab = 1)
            HudButtonId.RESET_CAMERA -> onResetCamera?.invoke()
            HudButtonId.TOGGLE_AUDIO -> onToggleAudio?.invoke()
            HudButtonId.OPEN_TUTORIAL -> onOpenTutorial?.invoke()

            HudButtonId.MODE_SWIPE -> setControlMode(ControlMode.SWIPE_360)
            HudButtonId.MODE_KEYPAD -> setControlMode(ControlMode.NOTATION_KEYPAD)

            HudButtonId.ACTION_SCRAMBLE -> controller.scramble(25)
            HudButtonId.ACTION_HINT -> controller.triggerHintStep()
            HudButtonId.ACTION_UNDO -> if (lastSnapshot.canUndo) controller.undo()
            HudButtonId.ACTION_RESET -> controller.resetSolved()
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
