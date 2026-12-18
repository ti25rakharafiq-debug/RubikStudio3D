package com.rubikstudio.pbr.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.rubikstudio.pbr.core.MoveCommand
import com.rubikstudio.pbr.core.PuzzleStateSnapshot
import com.rubikstudio.pbr.core.PuzzleType
import com.rubikstudio.pbr.engine.PuzzleController
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Keypad notasi algoritma taktil dengan pita riwayat gerakan (Move Tape),
 * tombol Undo/Redo/Hint, dan tata letak dinamis untuk semua 12 jenis Rubik.
 */
class NotationKeypadView @JvmOverloads constructor(
    context: Context,
    private var controller: PuzzleController? = null,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class KeySlot(
        val move: MoveCommand,
        val rect: RectF,
        val degreeBadge: String,
        val accentColor: Int
    )

    private enum class UtilityAction(val label: String) {
        UNDO("UNDO"),
        REDO("REDO"),
        HINT("HINT")
    }

    private data class UtilitySlot(
        val action: UtilityAction,
        val rect: RectF
    )

    private val panelRect = RectF()
    private val tapeRect = RectF()
    private val gridClipRect = RectF()

    private val keySlots = ArrayList<KeySlot>()
    private val utilitySlots = ArrayList<UtilitySlot>()
    private val moveHistoryTape = ArrayList<String>()

    private val tapeMax = 16

    private var cachedPuzzleType: PuzzleType? = null
    private var cachedMoves: List<MoveCommand> = emptyList()

    /** moveCount pada sinkronisasi terakhir; dipakai untuk membedakan gerak baru, Undo, dan Redo. */
    private var prevMoveCount = 0

    private var canUndo = false
    private var canRedo = false

    private var scrollOffsetY = 0f
    private var maxScrollY = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastTouchY = 0f
    private var isDraggingScroll = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var pressedKeyIndex = -1
    private var pressedUtility: UtilityAction? = null

    private val headerTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 11f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val tapeChipTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 12f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val keyMainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 15.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val keySubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 9.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val utilTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 11.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val scrollbarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.withAlpha(GlassTheme.ACCENT_CYAN, 0.45f)
        style = Paint.Style.FILL
    }
    private val tmpRect = RectF()

    fun bindController(ctrl: PuzzleController) {
        controller = ctrl
        syncWithSnapshot(ctrl.getSnapshot())
    }

    /** Pastikan elemen terakhir pita sama dengan label teratas tumpukan undo (self-heal). */
    private fun healTapeTail(label: String, allowHintPop: Boolean) {
        if (label.isEmpty()) return
        if (moveHistoryTape.isEmpty()) {
            moveHistoryTape.add(label)
            return
        }
        val lastIdx = moveHistoryTape.lastIndex
        if (moveHistoryTape[lastIdx] == label) return
        if (allowHintPop && lastIdx >= 1 && moveHistoryTape[lastIdx - 1] == label) {
            // Hint: langkah terakhir dibatalkan tanpa mengubah moveCount.
            moveHistoryTape.removeAt(lastIdx)
        } else {
            moveHistoryTape[lastIdx] = label
        }
    }

    fun syncWithSnapshot(snapshot: PuzzleStateSnapshot) {
        canUndo = snapshot.canUndo
        canRedo = snapshot.canRedo

        val label: String = snapshot.lastMoveLabel
        val count = snapshot.moveCount
        val puzzleChanged = cachedPuzzleType != snapshot.puzzleType

        if (puzzleChanged || count <= 0) {
            // Ganti puzzle / reset / acak baru -> pita bersih.
            moveHistoryTape.clear()
            if (count > 0 && label.isNotEmpty()) moveHistoryTape.add(label)
        } else if (count > prevMoveCount) {
            // Gerakan baru atau Redo -> tambahkan label.
            val added = count - prevMoveCount
            val fillers = min(added - 1, tapeMax - 1)
            for (i in 0 until fillers) moveHistoryTape.add("·")
            moveHistoryTape.add(if (label.isNotEmpty()) label else "·")
        } else if (count < prevMoveCount) {
            // Undo -> buang sejumlah selisih dari ujung pita (bukan menambah label lama).
            val pops = min(prevMoveCount - count, moveHistoryTape.size)
            for (i in 0 until pops) moveHistoryTape.removeAt(moveHistoryTape.lastIndex)
            healTapeTail(label, false)
        } else {
            healTapeTail(label, true)
        }
        while (moveHistoryTape.size > tapeMax) moveHistoryTape.removeAt(0)
        prevMoveCount = max(0, count)

        if (puzzleChanged) {
            cachedPuzzleType = snapshot.puzzleType
            cachedMoves = controller?.getAvailableMoves().orEmpty()
            scrollOffsetY = 0f
            rebuildLayout()
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildLayout()
    }

    private fun rebuildLayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = GlassTheme.dp(context, 10f)
        val gap = GlassTheme.dp(context, 6f)
        panelRect.set(0f, 0f, w, h)

        val topRowH = GlassTheme.dp(context, 34f)
        val utilW = GlassTheme.dp(context, 54f)

        // Baris 1: Undo / Redo / Hint di kanan, Move Tape di kiri
        utilitySlots.clear()
        var rightCursor = w - pad
        val actions = listOf(UtilityAction.HINT, UtilityAction.REDO, UtilityAction.UNDO)
        for (act in actions) {
            val r = RectF(rightCursor - utilW, pad, rightCursor, pad + topRowH)
            utilitySlots.add(UtilitySlot(act, r))
            rightCursor -= (utilW + gap * 0.75f)
        }
        tapeRect.set(pad, pad, max(pad + 40f, rightCursor), pad + topRowH)

        // Baris 2..N: Grid tombol notasi dinamis
        val gridTop = tapeRect.bottom + GlassTheme.dp(context, 8f)
        val gridBottom = h - pad
        gridClipRect.set(pad, gridTop, w - pad, max(gridTop + 10f, gridBottom))

        keySlots.clear()
        val moves = if (cachedMoves.isNotEmpty()) {
            cachedMoves
        } else {
            controller?.getAvailableMoves().orEmpty().also { cachedMoves = it }
        }
        if (moves.isEmpty()) {
            maxScrollY = 0f
            return
        }

        val cols = when {
            moves.size <= 8 -> 4
            moves.size <= 12 -> 4
            else -> 6
        }
        val availW = gridClipRect.width()
        val cellW = (availW - gap * (cols - 1)) / cols
        val cellH = GlassTheme.dp(context, 44f)

        val rows = ceil(moves.size.toDouble() / cols).toInt()
        val totalContentH = rows * cellH + max(0, rows - 1) * gap
        maxScrollY = max(0f, totalContentH - gridClipRect.height())
        scrollOffsetY = scrollOffsetY.coerceIn(0f, maxScrollY)

        for (i in moves.indices) {
            val move = moves[i]
            val r = i / cols
            val c = i % cols
            val left = gridClipRect.left + c * (cellW + gap)
            val top = gridClipRect.top + r * (cellH + gap)
            val rect = RectF(left, top, left + cellW, top + cellH)
            keySlots.add(
                KeySlot(
                    move = move,
                    rect = rect,
                    degreeBadge = formatTurnBadge(move),
                    accentColor = colorForMove(move)
                )
            )
        }
    }

    /** Sudut putar nominal puzzle aktif; dipakai bila MoveCommand tidak membawa sudut. */
    private fun nominalDeg(): Int = when (cachedPuzzleType) {
        PuzzleType.PYRAMINX, PuzzleType.MASTERMORPHIX, PuzzleType.SKEWB -> 120
        PuzzleType.MEGAMINX -> 72
        else -> 90
    }

    private fun formatTurnBadge(move: MoveCommand): String {
        val raw = abs(Math.toDegrees(move.angleRad.toDouble())).roundToInt()
        val deg = if (raw == 0) nominalDeg() else raw
        return when {
            move.label.endsWith("2") || deg >= 175 -> "180°"
            move.label.endsWith("'") -> "CCW $deg°"
            else -> "CW $deg°"
        }
    }

    private fun colorForMove(move: MoveCommand): Int = when {
        move.isWide -> GlassTheme.ACCENT_VIOLET
        move.label.endsWith("2") -> GlassTheme.ACCENT_AMBER
        move.label.endsWith("'") -> GlassTheme.ACCENT_CYAN
        else -> GlassTheme.ACCENT_EMERALD
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val corner = GlassTheme.dp(context, 18f)
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = panelRect,
            cornerRadius = corner,
            accentColor = null,
            isPressed = false,
            elevated = true,
            deepSurface = true
        )

        drawMoveTape(canvas)
        drawUtilityButtons(canvas)
        drawKeyGrid(canvas)
    }

    private fun drawMoveTape(canvas: Canvas) {
        val r = GlassTheme.dp(context, 10f)
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = tapeRect,
            cornerRadius = r,
            accentColor = null,
            isPressed = false,
            elevated = false,
            deepSurface = true
        )

        canvas.save()
        canvas.clipRect(tapeRect.left + 6f, tapeRect.top, tapeRect.right - 6f, tapeRect.bottom)

        if (moveHistoryTape.isEmpty()) {
            headerTitlePaint.textAlign = Paint.Align.LEFT
            val label = "PITA NOTASI • ${cachedPuzzleType?.displayName ?: "SIAP"}"
            val cy = tapeRect.centerY() - (headerTitlePaint.descent() + headerTitlePaint.ascent()) * 0.5f
            canvas.drawText(label, tapeRect.left + GlassTheme.dp(context, 10f), cy, headerTitlePaint)
        } else {
            val chipH = tapeRect.height() - GlassTheme.dp(context, 8f)
            val chipY = tapeRect.top + GlassTheme.dp(context, 4f)
            val chipPad = GlassTheme.dp(context, 8f)
            var cursorX = tapeRect.right - GlassTheme.dp(context, 6f)

            for (idx in moveHistoryTape.indices.reversed()) {
                val token = moveHistoryTape[idx]
                val isLatest = idx == moveHistoryTape.lastIndex
                val textW = tapeChipTextPaint.measureText(token)
                val chipW = max(GlassTheme.dp(context, 28f), textW + chipPad * 1.6f)
                val left = cursorX - chipW
                if (left < tapeRect.left - chipW) break

                tmpRect.set(left, chipY, cursorX, chipY + chipH)
                if (isLatest) {
                    GlassTheme.drawGlassChip(canvas, tmpRect, GlassTheme.ACCENT_CYAN, filled = true)
                    tapeChipTextPaint.color = GlassTheme.TEXT_PRIMARY
                } else {
                    GlassTheme.drawGlassChip(canvas, tmpRect, GlassTheme.TEXT_MUTED, filled = false)
                    tapeChipTextPaint.color = GlassTheme.TEXT_SECONDARY
                }
                val ty = tmpRect.centerY() - (tapeChipTextPaint.descent() + tapeChipTextPaint.ascent()) * 0.5f
                canvas.drawText(token, tmpRect.centerX(), ty, tapeChipTextPaint)
                cursorX = left - GlassTheme.dp(context, 4f)
            }
        }
        canvas.restore()
    }

    private fun drawUtilityButtons(canvas: Canvas) {
        val corner = GlassTheme.dp(context, 10f)
        for (slot in utilitySlots) {
            val enabled = when (slot.action) {
                UtilityAction.UNDO -> canUndo
                UtilityAction.REDO -> canRedo
                UtilityAction.HINT -> true
            }
            val accent = when {
                !enabled -> null
                slot.action == UtilityAction.HINT -> GlassTheme.ACCENT_AMBER
                else -> GlassTheme.ACCENT_CYAN
            }
            val pressed = enabled && pressedUtility == slot.action
            GlassTheme.drawGlassPanel(
                canvas = canvas,
                rect = slot.rect,
                cornerRadius = corner,
                accentColor = accent,
                isPressed = pressed,
                elevated = false
            )
            utilTextPaint.color = when {
                !enabled -> GlassTheme.TEXT_MUTED
                slot.action == UtilityAction.HINT -> GlassTheme.ACCENT_AMBER
                else -> GlassTheme.TEXT_PRIMARY
            }
            val ty = slot.rect.centerY() - (utilTextPaint.descent() + utilTextPaint.ascent()) * 0.5f
            canvas.drawText(slot.action.label, slot.rect.centerX(), ty, utilTextPaint)
        }
    }

    private fun drawKeyGrid(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(gridClipRect)

        val corner = GlassTheme.dp(context, 11f)
        for (i in keySlots.indices) {
            val slot = keySlots[i]
            tmpRect.set(
                slot.rect.left,
                slot.rect.top - scrollOffsetY,
                slot.rect.right,
                slot.rect.bottom - scrollOffsetY
            )
            if (tmpRect.bottom < gridClipRect.top || tmpRect.top > gridClipRect.bottom) continue

            val isPressed = (i == pressedKeyIndex && !isDraggingScroll)
            GlassTheme.drawGlassPanel(
                canvas = canvas,
                rect = tmpRect,
                cornerRadius = corner,
                accentColor = if (isPressed) slot.accentColor else GlassTheme.withAlpha(slot.accentColor, 0.55f),
                isPressed = isPressed,
                elevated = false
            )

            val mainY = tmpRect.centerY() - GlassTheme.dp(context, 2f)
            canvas.drawText(slot.move.label, tmpRect.centerX(), mainY, keyMainPaint)

            keySubPaint.color = GlassTheme.withAlpha(slot.accentColor, 0.9f)
            val subY = tmpRect.bottom - GlassTheme.dp(context, 6f)
            canvas.drawText(slot.degreeBadge, tmpRect.centerX(), subY, keySubPaint)
        }

        // Indikator scrollbar halus jika keypad memiliki lebih dari 3 baris
        if (maxScrollY > 1f) {
            val viewH = gridClipRect.height()
            val totalH = viewH + maxScrollY
            val barH = max(GlassTheme.dp(context, 18f), viewH * (viewH / totalH))
            val ratio = scrollOffsetY / maxScrollY
            val barTop = gridClipRect.top + (viewH - barH) * ratio
            val barW = GlassTheme.dp(context, 3f)
            tmpRect.set(gridClipRect.right - barW, barTop, gridClipRect.right, barTop + barH)
            canvas.drawRoundRect(tmpRect, barW * 0.5f, barW * 0.5f, scrollbarPaint)
        }

        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                lastTouchY = y
                isDraggingScroll = false
                pressedKeyIndex = -1
                pressedUtility = null

                for (slot in utilitySlots) {
                    if (slot.rect.contains(x, y)) {
                        pressedUtility = slot.action
                        invalidate()
                        return true
                    }
                }
                if (gridClipRect.contains(x, y)) {
                    pressedKeyIndex = hitTestKey(x, y + scrollOffsetY)
                    invalidate()
                    return true
                }
                return panelRect.contains(x, y)
            }

            MotionEvent.ACTION_MOVE -> {
                if (maxScrollY > 0f && gridClipRect.contains(downX, downY)) {
                    val dyTotal = abs(y - downY)
                    if (!isDraggingScroll && dyTotal > touchSlop) {
                        isDraggingScroll = true
                        pressedKeyIndex = -1
                    }
                    if (isDraggingScroll) {
                        val deltaY = lastTouchY - y
                        scrollOffsetY = (scrollOffsetY + deltaY).coerceIn(0f, maxScrollY)
                        lastTouchY = y
                        invalidate()
                        return true
                    }
                }
                lastTouchY = y
                return true
            }

            MotionEvent.ACTION_UP -> {
                val ctrl = controller
                if (!isDraggingScroll && ctrl != null) {
                    val util = pressedUtility
                    if (util != null) {
                        val hitUtil = utilitySlots.firstOrNull { it.action == util && it.rect.contains(x, y) }
                        if (hitUtil != null) {
                            when (util) {
                                UtilityAction.UNDO -> if (canUndo) ctrl.undo()
                                UtilityAction.REDO -> if (canRedo) ctrl.redo()
                                UtilityAction.HINT -> ctrl.triggerHintStep()
                            }
                        }
                    } else if (pressedKeyIndex in keySlots.indices) {
                        val hitIdx = hitTestKey(x, y + scrollOffsetY)
                        if (hitIdx == pressedKeyIndex) {
                            // Pita diperbarui dari snapshot (setelah animasi selesai), bukan di sini,
                            // agar tidak terjadi penambahan ganda dan Undo/Redo tetap sinkron.
                            ctrl.enqueueMove(keySlots[hitIdx].move)
                        }
                    }
                }
                pressedKeyIndex = -1
                pressedUtility = null
                isDraggingScroll = false
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedKeyIndex = -1
                pressedUtility = null
                isDraggingScroll = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTestKey(x: Float, contentY: Float): Int {
        for (i in keySlots.indices) {
            if (keySlots[i].rect.contains(x, contentY)) return i
        }
        return -1
    }
}
