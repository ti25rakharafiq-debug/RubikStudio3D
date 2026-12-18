package com.rubikstudio.pbr.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import com.rubikstudio.pbr.core.FinishMaterial
import com.rubikstudio.pbr.core.PuzzleCatalog
import com.rubikstudio.pbr.core.PuzzleFamily
import com.rubikstudio.pbr.core.PuzzleTier
import com.rubikstudio.pbr.core.PuzzleType
import com.rubikstudio.pbr.engine.PuzzleController
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Modal drawer glassmorphic slide-up untuk memilih seluruh 12 jenis Rubik
 * (ikon geometris custom, badge kategori, jumlah keping, deskripsi, indikator kesulitan)
 * dan 6 tema material PBR reflektif.
 *
 * Saat memilih 3×3 Mirror Blocks dengan finish bawaan (Crystal Glass) yang belum dipilih manual,
 * finish otomatis menjadi Mirror Titanium (monokrom metalik) agar tampil seperti Mirror Cube asli.
 */
class PuzzleSelectorSheet @JvmOverloads constructor(
    context: Context,
    private var controller: PuzzleController? = null,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class PuzzleCardSlot(
        val puzzle: PuzzleType,
        val rect: RectF
    )

    private data class TierHeaderSlot(
        val tier: PuzzleTier,
        val rect: RectF,
        val count: Int
    )

    private data class FinishCardSlot(
        val finish: FinishMaterial,
        val rect: RectF
    )

    private data class PuzzleInfo(
        val category: String,
        val pieces: String,
        val description: String,
        val accentOverride: Int? = null
    )

    private val puzzleInfoMap: Map<PuzzleType, PuzzleInfo> = mapOf(
        PuzzleType.CUBE_2X2 to PuzzleInfo(
            "KUBIK NxN", "8 keping",
            "8 sudut tanpa pusat & tepi. Cepat dan cocok untuk pemula; 3,67 juta kombinasi."
        ),
        PuzzleType.CUBE_3X3 to PuzzleInfo(
            "KUBIK NxN", "26 keping",
            "Standar WCA: 8 sudut, 12 tepi, 6 pusat tetap. Sekitar 4,3×10¹⁹ kombinasi."
        ),
        PuzzleType.CUBE_4X4 to PuzzleInfo(
            "KUBIK NxN", "56 keping",
            "Pusat dan tepi harus dipasangkan, tanpa pusat tetap. Ada kasus paritas OLL/PLL."
        ),
        PuzzleType.CUBE_5X5 to PuzzleInfo(
            "KUBIK NxN", "98 keping",
            "Pusat tetap kembali dengan 3 tepi per sisi. Menguji reduksi dan presisi."
        ),
        PuzzleType.CUBE_6X6 to PuzzleInfo(
            "KUBIK NxN", "152 keping",
            "Pusat 4×4 per sisi dan 4 keping tiap tepi. Kubus raksasa penuh kesabaran."
        ),
        PuzzleType.MIRROR_3X3 to PuzzleInfo(
            "MOD • METALIK", "26 keping",
            "Satu warna perak metalik. Keping berbeda ukuran, dikenali dari bentuknya.",
            accentOverride = 0xFFCBD5E1.toInt()
        ),
        PuzzleType.WINDMILL_3X3 to PuzzleInfo(
            "MOD KUBIK", "26 keping",
            "Irisan diagonal ala kincir. Bentuk keping berubah setiap lapisan diputar."
        ),
        PuzzleType.SPHERE_3X3 to PuzzleInfo(
            "MOD KUBIK", "26 keping",
            "Mekanisme 3×3 dalam cangkang bola kaca. Putaran terasa mulus dan membulat."
        ),
        PuzzleType.PYRAMINX to PuzzleInfo(
            "POLIHEDRAL", "14 keping",
            "Tetrahedron dengan 4 sumbu putar, 4 pucuk, 6 tepi. 933 ribu kombinasi."
        ),
        PuzzleType.MASTERMORPHIX to PuzzleInfo(
            "POLIHEDRAL", "4 warna",
            "Piramida bersisi lengkung 4 warna. Keping berubah bentuk saat diputar."
        ),
        PuzzleType.SKEWB to PuzzleInfo(
            "POLIHEDRAL", "14 keping",
            "4 sumbu putar 120° lewat sudut, dengan potongan berlian di tiap sisi."
        ),
        PuzzleType.MEGAMINX to PuzzleInfo(
            "POLIHEDRAL", "62 keping",
            "Dodekahedron 12 sisi dan 12 warna: 20 sudut, 30 tepi, sekitar 10⁶⁸ kombinasi."
        )
    )

    private val extraPuzzleInfoMap: Map<PuzzleType, PuzzleInfo> = mapOf(
        PuzzleType.PUZZLE_1X1 to PuzzleInfo(
            "KUBIK NxN", "1 keping",
            "Satu kubus dengan 6 sisi berwarna. Latihan orientasi dan notasi paling dasar."
        ),
        PuzzleType.PUZZLE_2X2X1 to PuzzleInfo(
            "MOD KUBIK", "4 keping",
            "Menara pipih 2×2×1. Putaran 180° dan hanya sedikit kombinasi."
        ),
        PuzzleType.IVY_CUBE to PuzzleInfo(
            "MOD SUDUT", "8 keping",
            "Putaran 120° pada sudut dengan 4 kelopak. Mudah dipahami dan cepat selesai."
        ),
        PuzzleType.REDI_CUBE to PuzzleInfo(
            "MOD SUDUT", "20 keping",
            "Putaran sudut bentuk kelopak: 8 sudut dan 12 tepi yang saling berpindah."
        ),
        PuzzleType.FISHER_CUBE to PuzzleInfo(
            "MOD SUDUT", "26 keping",
            "Mod 3×3 dengan putaran sudut. Bentuk keping berubah saat lapisan diputar."
        ),
        PuzzleType.SQUARE_1 to PuzzleInfo(
            "MOD BENTUK", "16 keping",
            "Dua lapis dengan keping 30° dan 60°. Bentuk dan warna harus dibereskan."
        ),
        PuzzleType.GIGAMINX to PuzzleInfo(
            "POLIHEDRAL", "5 lapis",
            "Megaminx raksasa berlapis 5. Ratusan keping di 12 sisi dodekahedron."
        ),
        PuzzleType.PUZZLE_7X7 to PuzzleInfo(
            "KUBIK NxN", "218 keping",
            "Kubus 7 lapisan dengan pusat 5×5 per sisi. Reduksi panjang dan penuh kesabaran."
        ),
        PuzzleType.GHOST_CUBE to PuzzleInfo(
            "MOD KUBIK", "26 keping",
            "Mod 3×3 dengan keping tak seragam sehingga warna tidak membantu."
        ),
        PuzzleType.PETAMINX to PuzzleInfo(
            "POLIHEDRAL", "7 lapis",
            "Megaminx 7 lapis. Ujian akhir dengan ribuan keping di 12 sisi."
        )
    )

    private fun infoFor(puzzle: PuzzleType): PuzzleInfo =
        puzzleInfoMap[puzzle] ?: extraPuzzleInfoMap[puzzle] ?: PuzzleInfo("RUBIK", "-", puzzle.subtitle)

    var onDismissed: (() -> Unit)? = null

    var isShowing: Boolean = false
        private set

    private val defaultFinish = FinishMaterial.CRYSTAL_GLASS

    private var activeTab: Int = 0 // 0 = 12 Rubik, 1 = 6 Material PBR
    private var selectedPuzzle: PuzzleType = PuzzleType.CUBE_3X3
    private var selectedFinish: FinishMaterial = FinishMaterial.CRYSTAL_GLASS

    // Kebijakan finish otomatis untuk Mirror Blocks
    private var finishChosenExplicitly = false
    private var autoMirrorApplied = false
    private var finishBeforeAutoMirror: FinishMaterial = FinishMaterial.CRYSTAL_GLASS

    private var openProgress: Float = 0f // 0f = tertutup, 1f = terbuka penuh
    private var sheetAnimator: ValueAnimator? = null

    private val sheetRect = RectF()
    private val handleRect = RectF()
    private val closeBtnRect = RectF()
    private val tab0Rect = RectF()
    private val tab1Rect = RectF()
    private val contentClipRect = RectF()

    private val puzzleSlots = ArrayList<PuzzleCardSlot>()
    private val headerSlots = ArrayList<TierHeaderSlot>()
    private val finishSlots = ArrayList<FinishCardSlot>()
    private val descLines = HashMap<PuzzleType, List<String>>()

    private var scrollOffsetY = 0f
    private var maxScrollY = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastTouchY = 0f
    private var isDraggingScroll = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var pressedPuzzle: PuzzleType? = null
    private var pressedFinish: FinishMaterial? = null

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55FFFFFF
        style = Paint.Style.FILL
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 15f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val tabPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 12.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val cardTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_PRIMARY
        textSize = GlassTheme.sp(context, 13f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val cardSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 10.5f)
    }
    private val cardDescPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 9.5f)
    }
    private val metaRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_SECONDARY
        textSize = GlassTheme.sp(context, 9.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    private val chipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 8.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val diffLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 9.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 9.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = GlassTheme.dp(context, 1.25f)
        strokeJoin = Paint.Join.ROUND
    }
    private val tierBadgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = GlassTheme.sp(context, 10.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val tierCountPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GlassTheme.TEXT_MUTED
        textSize = GlassTheme.sp(context, 10f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.RIGHT
    }
    private val tierLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = GlassTheme.dp(context, 1f)
    }
    private val iconPath = Path()
    private val tmpRect = RectF()
    private val cardRect = RectF()
    private val chipRect = RectF()

    init {
        visibility = GONE
    }

    fun bindController(ctrl: PuzzleController) {
        controller = ctrl
        val snap = ctrl.getSnapshot()
        selectedPuzzle = snap.puzzleType
        selectedFinish = snap.finish
    }

    fun show(initialTab: Int = 0) {
        controller?.getSnapshot()?.let {
            selectedPuzzle = it.puzzleType
            selectedFinish = it.finish
        }
        activeTab = initialTab.coerceIn(0, 1)
        scrollOffsetY = 0f
        isShowing = true
        visibility = VISIBLE
        rebuildLayout()
        animateTo(1f)
    }

    fun hide() {
        if (!isShowing && visibility != VISIBLE) return
        isShowing = false
        animateTo(0f) {
            visibility = GONE
            onDismissed?.invoke()
        }
    }

    private fun animateTo(target: Float, onEnd: (() -> Unit)? = null) {
        sheetAnimator?.cancel()
        val anim = ValueAnimator.ofFloat(openProgress, target)
        anim.duration = 230L
        anim.interpolator = DecelerateInterpolator(1.6f)
        anim.addUpdateListener {
            openProgress = it.animatedValue as Float
            invalidate()
        }
        if (onEnd != null) {
            anim.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (openProgress <= 0.01f && !isShowing) onEnd()
                }
            })
        }
        sheetAnimator = anim
        anim.start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildLayout()
    }

    private fun wrapLines(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val lines = ArrayList<String>()
        val words = text.split(' ')
        var current = ""
        var index = 0
        while (index < words.size) {
            val word = words[index]
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (current.isEmpty() || paint.measureText(candidate) <= maxWidth) {
                current = candidate
                index++
            } else {
                lines.add(current)
                current = ""
                if (lines.size >= maxLines) break
            }
        }
        if (current.isNotEmpty() && lines.size < maxLines) {
            lines.add(current)
        }
        if (index < words.size && lines.isNotEmpty()) {
            var last = lines[lines.lastIndex]
            while (last.isNotEmpty() && paint.measureText("$last…") > maxWidth) {
                last = last.dropLast(1)
            }
            lines[lines.lastIndex] = "$last…"
        }
        return lines
    }

    private fun drawTextFitLeft(canvas: Canvas, text: String, x: Float, y: Float, maxW: Float, paint: Paint) {
        val base = paint.textSize
        val measured = paint.measureText(text)
        if (maxW > 0f && measured > maxW) {
            paint.textSize = base * (maxW / measured)
        }
        canvas.drawText(text, x, y, paint)
        paint.textSize = base
    }

    private fun rebuildLayout() {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val sheetTop = h * 0.12f
        sheetRect.set(0f, sheetTop, w, h + GlassTheme.dp(context, 20f))

        val pad = GlassTheme.dp(context, 16f)
        val handleW = GlassTheme.dp(context, 42f)
        val handleH = GlassTheme.dp(context, 4f)
        handleRect.set((w - handleW) * 0.5f, sheetTop + GlassTheme.dp(context, 9f), (w + handleW) * 0.5f, sheetTop + GlassTheme.dp(context, 9f) + handleH)

        val closeSize = GlassTheme.dp(context, 32f)
        closeBtnRect.set(w - pad - closeSize, sheetTop + GlassTheme.dp(context, 18f), w - pad, sheetTop + GlassTheme.dp(context, 18f) + closeSize)

        val tabTop = closeBtnRect.bottom + GlassTheme.dp(context, 10f)
        val tabH = GlassTheme.dp(context, 36f)
        val gap = GlassTheme.dp(context, 10f)
        val tabW = (w - pad * 2f - gap) * 0.5f
        tab0Rect.set(pad, tabTop, pad + tabW, tabTop + tabH)
        tab1Rect.set(tab0Rect.right + gap, tabTop, w - pad, tabTop + tabH)

        val contentTop = tabTop + tabH + GlassTheme.dp(context, 12f)
        val contentBottom = h - GlassTheme.dp(context, 14f)
        contentClipRect.set(pad, contentTop, w - pad, max(contentTop + 20f, contentBottom))

        puzzleSlots.clear()
        finishSlots.clear()
        descLines.clear()

        val cols = 2
        val cardW = (contentClipRect.width() - gap) * 0.5f

        // Pembungkusan teks deskripsi per kartu (di-cache, bukan dihitung tiap frame)
        val descMaxW = cardW - GlassTheme.dp(context, 10f) * 2f
        for (p in PuzzleType.values()) {
            descLines[p] = wrapLines(infoFor(p).description, cardDescPaint, descMaxW, 3)
        }

        if (activeTab == 0) {
            headerSlots.clear()
            val cardH = GlassTheme.dp(context, 136f)
            val headerH = GlassTheme.dp(context, 30f)
            var cursorY = contentClipRect.top
            for (tier in PuzzleTier.values()) {
                val members = PuzzleCatalog.typesInTier(tier)
                if (members.isEmpty()) continue
                headerSlots.add(
                    TierHeaderSlot(
                        tier,
                        RectF(contentClipRect.left, cursorY, contentClipRect.right, cursorY + headerH),
                        members.size
                    )
                )
                cursorY += headerH + gap
                for (i in members.indices) {
                    val c = i % cols
                    val rowTop = cursorY + (i / cols) * (cardH + gap)
                    val left = contentClipRect.left + c * (cardW + gap)
                    puzzleSlots.add(PuzzleCardSlot(members[i], RectF(left, rowTop, left + cardW, rowTop + cardH)))
                }
                val rows = ceil(members.size.toDouble() / cols).toInt()
                cursorY += rows * cardH + max(0, rows - 1) * gap + gap
            }
            val totalH = (cursorY - gap) - contentClipRect.top
            maxScrollY = max(0f, totalH - contentClipRect.height())
        } else {
            val finishes = FinishMaterial.values()
            val cardH = GlassTheme.dp(context, 108f)
            for (i in finishes.indices) {
                val r = i / cols
                val c = i % cols
                val left = contentClipRect.left + c * (cardW + gap)
                val top = contentClipRect.top + r * (cardH + gap)
                finishSlots.add(FinishCardSlot(finishes[i], RectF(left, top, left + cardW, top + cardH)))
            }
            val rows = ceil(finishes.size.toDouble() / cols).toInt()
            val totalH = rows * cardH + max(0, rows - 1) * gap
            maxScrollY = max(0f, totalH - contentClipRect.height())
        }
        scrollOffsetY = scrollOffsetY.coerceIn(0f, maxScrollY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0 || openProgress <= 0.001f) return

        // Latar gelap scrim
        scrimPaint.color = GlassTheme.withAlpha(GlassTheme.SCRIM_DARK, openProgress * 0.72f)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

        val slideOffset = (1f - openProgress) * (height - sheetRect.top)
        canvas.save()
        canvas.translate(0f, slideOffset)

        val sheetCorner = GlassTheme.dp(context, 24f)
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = sheetRect,
            cornerRadius = sheetCorner,
            accentColor = GlassTheme.ACCENT_CYAN,
            isPressed = false,
            elevated = true,
            deepSurface = true
        )

        canvas.drawRoundRect(handleRect, handleRect.height() * 0.5f, handleRect.height() * 0.5f, handlePaint)

        val pad = GlassTheme.dp(context, 16f)
        val headerY = closeBtnRect.centerY() - (titlePaint.descent() + titlePaint.ascent()) * 0.5f
        canvas.drawText("STUDIO KOLEKSI & MATERIAL PBR", pad, headerY, titlePaint)

        // Tombol tutup (X)
        GlassTheme.drawGlassPanel(canvas, closeBtnRect, closeBtnRect.width() * 0.5f)
        iconStrokePaint.color = GlassTheme.TEXT_PRIMARY
        val cx = closeBtnRect.centerX()
        val cy = closeBtnRect.centerY()
        val arm = GlassTheme.dp(context, 5.5f)
        canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, iconStrokePaint)
        canvas.drawLine(cx + arm, cy - arm, cx - arm, cy + arm, iconStrokePaint)

        // Tab 0 & Tab 1
        drawTab(canvas, tab0Rect, "22 Jenis Rubik", activeTab == 0, GlassTheme.ACCENT_CYAN)
        drawTab(canvas, tab1Rect, "6 Material PBR", activeTab == 1, GlassTheme.ACCENT_AMBER)

        // Konten kartu
        canvas.save()
        canvas.clipRect(contentClipRect)
        if (activeTab == 0) {
            drawPuzzleCards(canvas)
        } else {
            drawFinishCards(canvas)
        }
        canvas.restore()

        canvas.restore()
    }

    private fun drawTab(canvas: Canvas, rect: RectF, label: String, selected: Boolean, accent: Int) {
        val corner = GlassTheme.dp(context, 12f)
        GlassTheme.drawGlassPanel(
            canvas = canvas,
            rect = rect,
            cornerRadius = corner,
            accentColor = if (selected) accent else null,
            isPressed = selected
        )
        tabPaint.color = if (selected) GlassTheme.TEXT_PRIMARY else GlassTheme.TEXT_SECONDARY
        val ty = rect.centerY() - (tabPaint.descent() + tabPaint.ascent()) * 0.5f
        canvas.drawText(label, rect.centerX(), ty, tabPaint)
    }

    private fun tierColor(tier: PuzzleTier): Int = when (tier) {
        PuzzleTier.EASIEST -> 0xFF86EFAC.toInt()     // hijau muda
        PuzzleTier.EASY -> 0xFF5EEAD4.toInt()        // mint
        PuzzleTier.MODERATE -> 0xFFFDE047.toInt()    // kuning
        PuzzleTier.MEDIUM_HARD -> 0xFFFDBA74.toInt() // oranye muda
        PuzzleTier.VERY_HARD -> 0xFFF97316.toInt()   // oranye tua
        PuzzleTier.HARDEST -> 0xFFFB7185.toInt()     // merah lembut
    }

    private fun tierLabel(tier: PuzzleTier): String = when (tier) {
        PuzzleTier.EASIEST -> "Easiest"
        PuzzleTier.EASY -> "Easy"
        PuzzleTier.MODERATE -> "Moderate"
        PuzzleTier.MEDIUM_HARD -> "Medium Hard"
        PuzzleTier.VERY_HARD -> "Very Hard"
        PuzzleTier.HARDEST -> "Hardest"
    }

    private fun drawTierHeaders(canvas: Canvas) {
        val padX = GlassTheme.dp(context, 10f)
        val badgeH = GlassTheme.dp(context, 22f)
        for (slot in headerSlots) {
            val top = slot.rect.top - scrollOffsetY
            val bottom = slot.rect.bottom - scrollOffsetY
            if (bottom < contentClipRect.top || top > contentClipRect.bottom) continue

            val color = tierColor(slot.tier)
            val label = tierLabel(slot.tier)
            val cy = (top + bottom) * 0.5f
            val badgeW = tierBadgePaint.measureText(label) + padX * 2f
            chipRect.set(slot.rect.left, cy - badgeH * 0.5f, slot.rect.left + badgeW, cy + badgeH * 0.5f)
            GlassTheme.drawGlassChip(canvas, chipRect, color, filled = true)
            tierBadgePaint.color = color
            canvas.drawText(
                label,
                chipRect.centerX(),
                chipRect.centerY() - (tierBadgePaint.descent() + tierBadgePaint.ascent()) * 0.5f,
                tierBadgePaint
            )

            val countText = "${slot.count} puzzle"
            val countW = tierCountPaint.measureText(countText)
            canvas.drawText(
                countText,
                slot.rect.right - GlassTheme.dp(context, 2f),
                cy - (tierCountPaint.descent() + tierCountPaint.ascent()) * 0.5f,
                tierCountPaint
            )

            val lineL = chipRect.right + GlassTheme.dp(context, 8f)
            val lineR = slot.rect.right - countW - GlassTheme.dp(context, 10f)
            if (lineR > lineL) {
                tierLinePaint.color = GlassTheme.withAlpha(color, 0.35f)
                canvas.drawLine(lineL, cy, lineR, cy, tierLinePaint)
            }
        }
    }

    private fun difficultyLabel(stars: Int): String = when (stars.coerceIn(1, 5)) {
        1 -> "Pemula"
        2 -> "Mudah"
        3 -> "Menengah"
        4 -> "Sulit"
        else -> "Pakar"
    }

    private fun difficultyColor(stars: Int): Int = when (stars.coerceIn(1, 5)) {
        1, 2 -> GlassTheme.ACCENT_EMERALD
        3 -> GlassTheme.ACCENT_AMBER
        else -> GlassTheme.ACCENT_CORAL
    }

    private fun drawPuzzleCards(canvas: Canvas) {
        val corner = GlassTheme.dp(context, 15f)
        val pad = GlassTheme.dp(context, 10f)
        val iconSize = GlassTheme.dp(context, 40f)

        drawTierHeaders(canvas)

        for (slot in puzzleSlots) {
            cardRect.set(
                slot.rect.left,
                slot.rect.top - scrollOffsetY,
                slot.rect.right,
                slot.rect.bottom - scrollOffsetY
            )
            if (cardRect.bottom < contentClipRect.top || cardRect.top > contentClipRect.bottom) continue

            val puzzle = slot.puzzle
            val info = infoFor(puzzle)
            val isSelected = puzzle == selectedPuzzle
            val isPressed = puzzle == pressedPuzzle && !isDraggingScroll
            val familyAccent = info.accentOverride ?: when (puzzle.family) {
                PuzzleFamily.CUBIC -> GlassTheme.ACCENT_CYAN
                PuzzleFamily.CUBIC_MOD -> GlassTheme.ACCENT_AMBER
                PuzzleFamily.POLYHEDRAL -> GlassTheme.ACCENT_EMERALD
            }

            GlassTheme.drawGlassPanel(
                canvas = canvas,
                rect = cardRect,
                cornerRadius = corner,
                accentColor = if (isSelected) GlassTheme.ACCENT_CYAN else if (isPressed) familyAccent else null,
                isPressed = isPressed || isSelected
            )

            // Ikon geometris di kiri atas
            drawPuzzleGeometricIcon(
                canvas = canvas,
                puzzle = puzzle,
                cx = cardRect.left + pad + iconSize * 0.5f,
                cy = cardRect.top + pad + iconSize * 0.5f,
                radius = iconSize * 0.45f
            )

            // Badge kategori (chip) di kanan atas
            val rightEdge = cardRect.right - pad
            val chipW = chipPaint.measureText(info.category) + GlassTheme.dp(context, 12f)
            chipRect.set(
                rightEdge - chipW,
                cardRect.top + pad,
                rightEdge,
                cardRect.top + pad + GlassTheme.dp(context, 15f)
            )
            GlassTheme.drawGlassChip(canvas, chipRect, familyAccent, filled = isSelected)
            chipPaint.color = familyAccent
            canvas.drawText(
                info.category,
                chipRect.centerX(),
                chipRect.centerY() - (chipPaint.descent() + chipPaint.ascent()) * 0.5f,
                chipPaint
            )

            // Jumlah keping + penanda aktif
            metaRightPaint.color = GlassTheme.TEXT_SECONDARY
            canvas.drawText(info.pieces, rightEdge, cardRect.top + pad + GlassTheme.dp(context, 28f), metaRightPaint)
            if (isSelected) {
                metaRightPaint.color = GlassTheme.ACCENT_CYAN
                canvas.drawText("AKTIF", rightEdge, cardRect.top + pad + GlassTheme.dp(context, 40f), metaRightPaint)
            }

            // Nama
            val textX = cardRect.left + pad
            val textMaxW = cardRect.width() - pad * 2f
            drawTextFitLeft(
                canvas,
                puzzle.displayName,
                textX,
                cardRect.top + GlassTheme.dp(context, 70f),
                textMaxW,
                cardTitlePaint
            )

            // Deskripsi (maks. 3 baris)
            val lines = descLines[puzzle].orEmpty()
            for (i in lines.indices) {
                canvas.drawText(
                    lines[i],
                    textX,
                    cardRect.top + GlassTheme.dp(context, 83f + i * 11.5f),
                    cardDescPaint
                )
            }

            // Indikator kesulitan: 5 segmen + label
            val stars = puzzle.difficultyStars.coerceIn(1, 5)
            val diffColor = difficultyColor(stars)
            val segW = GlassTheme.dp(context, 9f)
            val segH = GlassTheme.dp(context, 4f)
            val segGap = GlassTheme.dp(context, 3f)
            val rowCy = cardRect.top + GlassTheme.dp(context, 123f)
            iconFillPaint.shader = null
            for (s in 0 until 5) {
                val l = textX + s * (segW + segGap)
                tmpRect.set(l, rowCy - segH * 0.5f, l + segW, rowCy + segH * 0.5f)
                iconFillPaint.color = if (s < stars) diffColor else 0x33FFFFFF
                canvas.drawRoundRect(tmpRect, segH * 0.5f, segH * 0.5f, iconFillPaint)
            }
            diffLabelPaint.color = diffColor
            canvas.drawText(
                difficultyLabel(stars),
                textX + 5 * segW + 4 * segGap + GlassTheme.dp(context, 7f),
                rowCy + GlassTheme.dp(context, 3.5f),
                diffLabelPaint
            )
        }
    }

    private fun drawPuzzleGeometricIcon(
        canvas: Canvas,
        puzzle: PuzzleType,
        cx: Float,
        cy: Float,
        radius: Float
    ) {
        when (puzzle) {
            PuzzleType.CUBE_2X2,
            PuzzleType.CUBE_3X3,
            PuzzleType.CUBE_4X4,
            PuzzleType.CUBE_5X5,
            PuzzleType.CUBE_6X6 -> drawIsometricCubeIcon(canvas, cx, cy, radius, puzzle.gridN, false)

            PuzzleType.MIRROR_3X3 -> drawMirrorBlocksIcon(canvas, cx, cy, radius)
            PuzzleType.WINDMILL_3X3 -> drawIsometricCubeIcon(canvas, cx, cy, radius, 3, true)
            PuzzleType.SPHERE_3X3 -> drawSpherePuzzleIcon(canvas, cx, cy, radius)
            PuzzleType.PYRAMINX -> drawPyraminxIcon(canvas, cx, cy, radius, curved = false)
            PuzzleType.MASTERMORPHIX -> drawPyraminxIcon(canvas, cx, cy, radius, curved = true)
            PuzzleType.SKEWB -> drawSkewbIcon(canvas, cx, cy, radius)
            PuzzleType.MEGAMINX -> drawMegaminxIcon(canvas, cx, cy, radius)
            PuzzleType.PUZZLE_1X1 -> drawIsometricCubeIcon(canvas, cx, cy, radius, 1, false)
            PuzzleType.PUZZLE_2X2X1 -> drawIsometricCubeIcon(canvas, cx, cy, radius, 2, false)
            PuzzleType.IVY_CUBE -> drawIsometricCubeIcon(canvas, cx, cy, radius, 2, true)
            PuzzleType.REDI_CUBE,
            PuzzleType.FISHER_CUBE,
            PuzzleType.GHOST_CUBE -> drawIsometricCubeIcon(canvas, cx, cy, radius, 3, true)
            PuzzleType.SQUARE_1 -> drawSkewbIcon(canvas, cx, cy, radius)
            PuzzleType.PUZZLE_7X7 -> drawIsometricCubeIcon(canvas, cx, cy, radius, 5, false)
            PuzzleType.GIGAMINX,
            PuzzleType.PETAMINX -> drawMegaminxIcon(canvas, cx, cy, radius)
        }
    }

    private fun drawIsometricCubeIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        gridN: Int,
        windmillSkew: Boolean
    ) {
        val dx = r * 0.866f
        val dy = r * 0.5f

        val topX = cx; val topY = cy - r
        val midX = cx; val midY = cy
        val botX = cx; val botY = cy + r
        val ulX = cx - dx; val ulY = cy - dy
        val urX = cx + dx; val urY = cy - dy
        val blX = cx - dx; val blY = cy + dy
        val brX = cx + dx; val brY = cy + dy

        // Sisi atas (Putih/Es)
        iconPath.reset()
        iconPath.moveTo(topX, topY)
        iconPath.lineTo(urX, urY)
        iconPath.lineTo(midX, midY)
        iconPath.lineTo(ulX, ulY)
        iconPath.close()
        iconFillPaint.color = 0xFFE2E8F0.toInt()
        canvas.drawPath(iconPath, iconFillPaint)

        // Sisi kiri (Biru/Cyan)
        iconPath.reset()
        iconPath.moveTo(ulX, ulY)
        iconPath.lineTo(midX, midY)
        iconPath.lineTo(botX, botY)
        iconPath.lineTo(blX, blY)
        iconPath.close()
        iconFillPaint.color = 0xFF0284C7.toInt()
        canvas.drawPath(iconPath, iconFillPaint)

        // Sisi kanan (Merah/Oranye)
        iconPath.reset()
        iconPath.moveTo(midX, midY)
        iconPath.lineTo(urX, urY)
        iconPath.lineTo(brX, brY)
        iconPath.lineTo(botX, botY)
        iconPath.close()
        iconFillPaint.color = 0xFFEA580C.toInt()
        canvas.drawPath(iconPath, iconFillPaint)

        // Garis kisi N x N
        iconStrokePaint.color = 0xCC090D14.toInt()
        val steps = min(gridN, 5)
        for (i in 1 until steps) {
            val t = i.toFloat() / steps
            if (windmillSkew) {
                // Garis diagonal khas Windmill
                canvas.drawLine(
                    ulX + (urX - ulX) * t, ulY + (urY - ulY) * t,
                    midX + (botX - midX) * t, midY + (botY - midY) * t,
                    iconStrokePaint
                )
            } else {
                // Grid atas
                canvas.drawLine(
                    topX + (ulX - topX) * t, topY + (ulY - topY) * t,
                    urX + (midX - urX) * t, urY + (midY - urY) * t,
                    iconStrokePaint
                )
                canvas.drawLine(
                    topX + (urX - topX) * t, topY + (urY - topY) * t,
                    ulX + (midX - ulX) * t, ulY + (midY - ulY) * t,
                    iconStrokePaint
                )
                // Grid kiri & kanan vertikal
                canvas.drawLine(
                    ulX + (midX - ulX) * t, ulY + (midY - ulY) * t,
                    blX + (botX - blX) * t, blY + (botY - blY) * t,
                    iconStrokePaint
                )
                canvas.drawLine(
                    midX + (urX - midX) * t, midY + (urY - midY) * t,
                    botX + (brX - botX) * t, botY + (brY - botY) * t,
                    iconStrokePaint
                )
            }
            // Garis horizontal kiri & kanan
            canvas.drawLine(
                ulX + (blX - ulX) * t, ulY + (blY - ulY) * t,
                midX + (botX - midX) * t, midY + (botY - midY) * t,
                iconStrokePaint
            )
            canvas.drawLine(
                midX + (botX - midX) * t, midY + (botY - midY) * t,
                urX + (brX - urX) * t, urY + (brY - urY) * t,
                iconStrokePaint
            )
        }
    }

    private fun drawMirrorBlocksIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        // Tiga blok perak metalik monokrom bertingkat asimetris
        val blocks = listOf(
            RectF(cx - r * 0.9f, cy - r * 0.5f, cx - r * 0.1f, cy + r * 0.85f),
            RectF(cx - r * 0.25f, cy - r * 0.95f, cx + r * 0.45f, cy + r * 0.65f),
            RectF(cx + r * 0.25f, cy - r * 0.35f, cx + r * 0.95f, cy + r * 0.95f)
        )
        val shades = listOf(0xFF94A3B8.toInt(), 0xFFE2E8F0.toInt(), 0xFF64748B.toInt())
        iconStrokePaint.color = 0xFF0F172A.toInt()
        for (i in blocks.indices) {
            iconFillPaint.color = shades[i]
            canvas.drawRoundRect(blocks[i], 4f, 4f, iconFillPaint)
            canvas.drawRoundRect(blocks[i], 4f, 4f, iconStrokePaint)
        }
    }

    private fun drawSpherePuzzleIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        iconFillPaint.shader = RadialGradient(
            cx - r * 0.3f, cy - r * 0.35f, r * 1.35f,
            intArrayOf(0xFF67E8F9.toInt(), 0xFF0284C7.toInt(), 0xFF0F172A.toInt()),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 0.92f, iconFillPaint)
        iconFillPaint.shader = null

        iconStrokePaint.color = 0x99090D14.toInt()
        canvas.drawCircle(cx, cy, r * 0.92f, iconStrokePaint)
        tmpRect.set(cx - r * 0.92f, cy - r * 0.35f, cx + r * 0.92f, cy + r * 0.35f)
        canvas.drawArc(tmpRect, 0f, 180f, false, iconStrokePaint)
        tmpRect.set(cx - r * 0.38f, cy - r * 0.92f, cx + r * 0.38f, cy + r * 0.92f)
        canvas.drawOval(tmpRect, iconStrokePaint)
    }

    private fun drawPyraminxIcon(canvas: Canvas, cx: Float, cy: Float, r: Float, curved: Boolean) {
        val topX = cx
        val topY = cy - r * 0.95f
        val leftX = cx - r * 0.92f
        val leftY = cy + r * 0.78f
        val rightX = cx + r * 0.92f
        val rightY = cy + r * 0.78f
        val ridgeX = cx + r * 0.08f
        val ridgeY = cy + r * 0.88f

        // Sisi kiri piramida (Hijau)
        iconPath.reset()
        iconPath.moveTo(topX, topY)
        if (curved) iconPath.quadTo(cx - r * 0.65f, cy - r * 0.1f, leftX, leftY) else iconPath.lineTo(leftX, leftY)
        iconPath.lineTo(ridgeX, ridgeY)
        iconPath.close()
        iconFillPaint.color = 0xFF10B981.toInt()
        canvas.drawPath(iconPath, iconFillPaint)

        // Sisi kanan piramida (Kuning/Amber)
        iconPath.reset()
        iconPath.moveTo(topX, topY)
        iconPath.lineTo(ridgeX, ridgeY)
        if (curved) iconPath.quadTo(cx + r * 0.65f, cy - r * 0.1f, rightX, rightY) else iconPath.lineTo(rightX, rightY)
        iconPath.close()
        iconFillPaint.color = 0xFFF59E0B.toInt()
        canvas.drawPath(iconPath, iconFillPaint)

        iconStrokePaint.color = 0xCC090D14.toInt()
        canvas.drawLine(topX, topY, ridgeX, ridgeY, iconStrokePaint)
        canvas.drawLine(
            (topX + leftX) * 0.5f, (topY + leftY) * 0.5f,
            (topX + rightX) * 0.5f, (topY + rightY) * 0.5f,
            iconStrokePaint
        )
    }

    private fun drawSkewbIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        drawIsometricCubeIcon(canvas, cx, cy, r, 1, false)
        val dx = r * 0.866f
        val dy = r * 0.5f
        iconStrokePaint.color = GlassTheme.ACCENT_AMBER
        // Potongan diagonal berlian di setiap sisi Skewb
        canvas.drawLine(cx - dx * 0.5f, cy - dy * 1.5f, cx + dx * 0.5f, cy - dy * 1.5f, iconStrokePaint)
        canvas.drawLine(cx - dx * 0.5f, cy - dy * 1.5f, cx - dx * 0.5f, cy + dy * 0.5f, iconStrokePaint)
        canvas.drawLine(cx + dx * 0.5f, cy - dy * 1.5f, cx + dx * 0.5f, cy + dy * 0.5f, iconStrokePaint)
        canvas.drawLine(cx - dx * 0.5f, cy + dy * 0.5f, cx, cy + r, iconStrokePaint)
        canvas.drawLine(cx + dx * 0.5f, cy + dy * 0.5f, cx, cy + r, iconStrokePaint)
    }

    private fun drawMegaminxIcon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        iconPath.reset()
        for (i in 0 until 5) {
            val angle = Math.toRadians(-90.0 + i * 72.0)
            val px = cx + (cos(angle) * r * 0.92f).toFloat()
            val py = cy + (sin(angle) * r * 0.92f).toFloat()
            if (i == 0) iconPath.moveTo(px, py) else iconPath.lineTo(px, py)
        }
        iconPath.close()
        iconFillPaint.color = 0xFF8B5CF6.toInt()
        canvas.drawPath(iconPath, iconFillPaint)

        iconStrokePaint.color = 0xCC090D14.toInt()
        canvas.drawPath(iconPath, iconStrokePaint)

        // Pentagon bintang dalam
        iconPath.reset()
        for (i in 0 until 5) {
            val angle = Math.toRadians(-90.0 + i * 72.0)
            val px = cx + (cos(angle) * r * 0.46f).toFloat()
            val py = cy + (sin(angle) * r * 0.46f).toFloat()
            if (i == 0) iconPath.moveTo(px, py) else iconPath.lineTo(px, py)
        }
        iconPath.close()
        iconFillPaint.color = 0xFFEC4899.toInt()
        canvas.drawPath(iconPath, iconFillPaint)
        canvas.drawPath(iconPath, iconStrokePaint)
    }

    private fun drawFinishCards(canvas: Canvas) {
        val corner = GlassTheme.dp(context, 15f)
        val pad = GlassTheme.dp(context, 11f)
        val orbRadius = GlassTheme.dp(context, 18f)

        for (slot in finishSlots) {
            cardRect.set(
                slot.rect.left,
                slot.rect.top - scrollOffsetY,
                slot.rect.right,
                slot.rect.bottom - scrollOffsetY
            )
            if (cardRect.bottom < contentClipRect.top || cardRect.top > contentClipRect.bottom) continue

            val isSelected = slot.finish == selectedFinish
            val isPressed = slot.finish == pressedFinish && !isDraggingScroll
            val isRecommended = selectedPuzzle == PuzzleType.MIRROR_3X3 &&
                slot.finish == FinishMaterial.MIRROR_TITANIUM

            GlassTheme.drawGlassPanel(
                canvas = canvas,
                rect = cardRect,
                cornerRadius = corner,
                accentColor = if (isSelected) GlassTheme.ACCENT_AMBER else if (isRecommended) GlassTheme.ACCENT_VIOLET else null,
                isPressed = isPressed || isSelected
            )

            // Bola pratinjau material PBR
            val orbCx = cardRect.left + pad + orbRadius
            val orbCy = cardRect.top + pad + orbRadius
            drawMaterialOrb(canvas, slot.finish, orbCx, orbCy, orbRadius)

            if (isSelected) {
                badgePaint.color = GlassTheme.ACCENT_AMBER
                canvas.drawText("DIPAKAI", cardRect.right - pad, cardRect.top + pad + GlassTheme.dp(context, 11f), badgePaint)
            } else if (isRecommended) {
                badgePaint.color = GlassTheme.ACCENT_VIOLET
                canvas.drawText("DISARANKAN", cardRect.right - pad, cardRect.top + pad + GlassTheme.dp(context, 11f), badgePaint)
            }

            val titleY = cardRect.bottom - GlassTheme.dp(context, 28f)
            drawTextFitLeft(
                canvas,
                slot.finish.displayName,
                cardRect.left + pad,
                titleY,
                cardRect.width() - pad * 2f,
                cardTitlePaint
            )

            val specText = "Metal ${(slot.finish.metallic * 100).toInt()}% • Coat ${(slot.finish.clearcoat * 100).toInt()}%"
            val subY = cardRect.bottom - GlassTheme.dp(context, 12f)
            drawTextFitLeft(
                canvas,
                specText,
                cardRect.left + pad,
                subY,
                cardRect.width() - pad * 2f,
                cardSubPaint
            )
        }
    }

    private fun drawMaterialOrb(
        canvas: Canvas,
        finish: FinishMaterial,
        cx: Float,
        cy: Float,
        r: Float
    ) {
        val colors = when (finish) {
            FinishMaterial.CRYSTAL_GLASS -> intArrayOf(0xFFFFFFFF.toInt(), 0xFF38BDF8.toInt(), 0xFF0C4A6E.toInt())
            FinishMaterial.MIRROR_TITANIUM -> intArrayOf(0xFFF8FAFC.toInt(), 0xFF94A3B8.toInt(), 0xFF1E293B.toInt())
            FinishMaterial.CARBON_GOLD -> intArrayOf(0xFFFDE047.toInt(), 0xFFB45309.toInt(), 0xFF111827.toInt())
            FinishMaterial.FROSTED_QUARTZ -> intArrayOf(0xFFF1F5F9.toInt(), 0xFFA7F3D0.toInt(), 0xFF334155.toInt())
            FinishMaterial.NEON_OBSIDIAN -> intArrayOf(0xFF22D3EE.toInt(), 0xFF7C3AED.toInt(), 0xFF090D16.toInt())
            FinishMaterial.CLASSIC_COMPETITION -> intArrayOf(0xFFFB7185.toInt(), 0xFFE11D48.toInt(), 0xFF4C0519.toInt())
        }
        iconFillPaint.shader = RadialGradient(
            cx - r * 0.35f, cy - r * 0.35f, r * 1.35f,
            colors, floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, iconFillPaint)
        iconFillPaint.shader = null

        iconStrokePaint.color = GlassTheme.withAlpha(colors[0], 0.75f)
        canvas.drawCircle(cx, cy, r, iconStrokePaint)
    }

    /**
     * Mirror Blocks di dunia nyata berwarna perak metalik monokrom. Bila pengguna memilih puzzle ini
     * dan finish masih bawaan (belum dipilih manual), otomatis pakai Mirror Titanium. Saat pindah ke puzzle
     * lain dan finish masih hasil otomatis tadi, finish dikembalikan ke sebelumnya.
     */
    private fun applyFinishPolicyForPuzzle(puzzle: PuzzleType) {
        val ctrl = controller ?: return
        val currentFinish = try {
            ctrl.getSnapshot().finish
        } catch (_: Throwable) {
            selectedFinish
        }
        if (puzzle == PuzzleType.MIRROR_3X3) {
            if (!finishChosenExplicitly && currentFinish == defaultFinish) {
                finishBeforeAutoMirror = currentFinish
                autoMirrorApplied = true
                selectedFinish = FinishMaterial.MIRROR_TITANIUM
                ctrl.selectFinish(FinishMaterial.MIRROR_TITANIUM)
            }
        } else if (autoMirrorApplied) {
            autoMirrorApplied = false
            if (currentFinish == FinishMaterial.MIRROR_TITANIUM) {
                selectedFinish = finishBeforeAutoMirror
                ctrl.selectFinish(finishBeforeAutoMirror)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isShowing && openProgress <= 0.01f) return false

        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                lastTouchY = y
                isDraggingScroll = false
                pressedPuzzle = null
                pressedFinish = null

                // Ketuk di luar sheet menutup drawer
                if (y < sheetRect.top) {
                    hide()
                    return true
                }
                if (closeBtnRect.contains(x, y)) {
                    hide()
                    return true
                }
                if (tab0Rect.contains(x, y)) {
                    if (activeTab != 0) {
                        activeTab = 0
                        scrollOffsetY = 0f
                        rebuildLayout()
                        invalidate()
                    }
                    return true
                }
                if (tab1Rect.contains(x, y)) {
                    if (activeTab != 1) {
                        activeTab = 1
                        scrollOffsetY = 0f
                        rebuildLayout()
                        invalidate()
                    }
                    return true
                }
                if (contentClipRect.contains(x, y)) {
                    if (activeTab == 0) {
                        pressedPuzzle = hitTestPuzzle(x, y + scrollOffsetY)
                    } else {
                        pressedFinish = hitTestFinish(x, y + scrollOffsetY)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (maxScrollY > 0f && contentClipRect.contains(downX, downY)) {
                    if (!isDraggingScroll && abs(y - downY) > touchSlop) {
                        isDraggingScroll = true
                        pressedPuzzle = null
                        pressedFinish = null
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
                if (!isDraggingScroll) {
                    if (activeTab == 0 && pressedPuzzle != null) {
                        val hit = hitTestPuzzle(x, y + scrollOffsetY)
                        if (hit == pressedPuzzle && hit != null) {
                            selectedPuzzle = hit
                            controller?.selectPuzzle(hit)
                            applyFinishPolicyForPuzzle(hit)
                            hide()
                        }
                    } else if (activeTab == 1 && pressedFinish != null) {
                        val hit = hitTestFinish(x, y + scrollOffsetY)
                        if (hit == pressedFinish && hit != null) {
                            selectedFinish = hit
                            finishChosenExplicitly = true
                            autoMirrorApplied = false
                            controller?.selectFinish(hit)
                            hide()
                        }
                    }
                }
                pressedPuzzle = null
                pressedFinish = null
                isDraggingScroll = false
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedPuzzle = null
                pressedFinish = null
                isDraggingScroll = false
                invalidate()
                return true
            }
        }
        return true
    }

    private fun hitTestPuzzle(x: Float, contentY: Float): PuzzleType? =
        puzzleSlots.firstOrNull { it.rect.contains(x, contentY) }?.puzzle

    private fun hitTestFinish(x: Float, contentY: Float): FinishMaterial? =
        finishSlots.firstOrNull { it.rect.contains(x, contentY) }?.finish
}
