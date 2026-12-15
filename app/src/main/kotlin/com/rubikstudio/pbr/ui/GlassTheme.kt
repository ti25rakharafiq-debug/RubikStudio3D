package com.rubikstudio.pbr.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Palet visual & utilitas rendering kaca taktil (Obsidian Frosted Glass)
 * untuk seluruh antarmuka Rubik Studio 3D.
 */
object GlassTheme {

    // Permukaan kaca gelap berlapis
    const val BG_OBSIDIAN: Int = 0xCC101722.toInt()
    const val BG_OBSIDIAN_DEEP: Int = 0xEB0B1018.toInt()
    const val BG_CARD: Int = 0xBD162030.toInt()
    const val BG_CARD_PRESSED: Int = 0xEB223147.toInt()
    const val BG_PILL_TRACK: Int = 0xB8090E16.toInt()
    const val SCRIM_DARK: Int = 0xA604070C.toInt()

    // Garis tepi specular & bayangan
    const val BORDER_SPECULAR: Int = 0x5EFFFFFF
    const val BORDER_SUBTLE: Int = 0x26FFFFFF
    const val HIGHLIGHT_TOP: Int = 0x33FFFFFF
    const val SHADOW_AMBIENT: Int = 0x66020408

    // Tipografi
    const val TEXT_PRIMARY: Int = 0xFFF1F5F9.toInt()
    const val TEXT_SECONDARY: Int = 0xFF94A3B8.toInt()
    const val TEXT_MUTED: Int = 0xFF64748B.toInt()

    // Aksen semantik
    const val ACCENT_CYAN: Int = 0xFF22D3EE.toInt()
    const val ACCENT_AMBER: Int = 0xFFFFB020.toInt()
    const val ACCENT_EMERALD: Int = 0xFF34D399.toInt()
    const val ACCENT_CORAL: Int = 0xFFFF5A4F.toInt()
    const val ACCENT_VIOLET: Int = 0xFFA78BFA.toInt()

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val tmpRect = RectF()

    fun dp(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun sp(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.scaledDensity

    fun withAlpha(color: Int, alphaFraction: Float): Int {
        val clamped = alphaFraction.coerceIn(0f, 1f)
        val a = (clamped * 255f).toInt() and 0xFF
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val a = (((c1 ushr 24) and 0xFF) * inv + ((c2 ushr 24) and 0xFF) * t).toInt()
        val r = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * t).toInt()
        val g = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * t).toInt()
        val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Menggambar panel kaca berlapis dengan gradien kedalaman, pantulan tepi atas (specular sheen),
     * serta garis tepi halus anti-aliased.
     */
    fun drawGlassPanel(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        accentColor: Int? = null,
        isPressed: Boolean = false,
        elevated: Boolean = false,
        deepSurface: Boolean = false
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f) return

        if (elevated) {
            shadowPaint.color = SHADOW_AMBIENT
            tmpRect.set(rect.left, rect.top + 3f, rect.right, rect.bottom + 7f)
            canvas.drawRoundRect(tmpRect, cornerRadius, cornerRadius, shadowPaint)
        }

        val baseTop = when {
            isPressed -> BG_CARD_PRESSED
            deepSurface -> BG_OBSIDIAN_DEEP
            else -> BG_OBSIDIAN
        }
        val baseBottom = when {
            isPressed -> 0xE6152030.toInt()
            deepSurface -> 0xF2080C12.toInt()
            else -> 0xD90B1018.toInt()
        }

        val topFill = if (accentColor != null) {
            blendColors(baseTop, withAlpha(accentColor, 0.28f), if (isPressed) 0.42f else 0.24f)
        } else {
            baseTop
        }
        val bottomFill = if (accentColor != null) {
            blendColors(baseBottom, withAlpha(accentColor, 0.14f), 0.16f)
        } else {
            baseBottom
        }

        fillPaint.shader = LinearGradient(
            rect.left, rect.top,
            rect.left, rect.bottom,
            topFill, bottomFill,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, fillPaint)
        fillPaint.shader = null

        // Kilau pantulan cahaya di 42% bagian atas kaca
        val sheenHeight = min(rect.height() * 0.44f, max(12f, cornerRadius * 1.6f))
        tmpRect.set(rect.left + 1f, rect.top + 1f, rect.right - 1f, rect.top + sheenHeight)
        val sheenStart = if (accentColor != null) {
            blendColors(HIGHLIGHT_TOP, withAlpha(accentColor, 0.32f), 0.35f)
        } else {
            HIGHLIGHT_TOP
        }
        sheenPaint.shader = LinearGradient(
            tmpRect.left, tmpRect.top,
            tmpRect.left, tmpRect.bottom,
            sheenStart, 0x00FFFFFF,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(tmpRect, cornerRadius, cornerRadius, sheenPaint)
        sheenPaint.shader = null

        // Garis tepi kaca specular
        val strokeWidth = if (accentColor != null) 2.2f else 1.5f
        borderPaint.strokeWidth = strokeWidth
        val borderTop = if (accentColor != null) withAlpha(accentColor, 0.85f) else BORDER_SPECULAR
        val borderBottom = if (accentColor != null) withAlpha(accentColor, 0.30f) else BORDER_SUBTLE
        borderPaint.shader = LinearGradient(
            rect.left, rect.top,
            rect.right, rect.bottom,
            borderTop, borderBottom,
            Shader.TileMode.CLAMP
        )
        tmpRect.set(
            rect.left + strokeWidth * 0.5f,
            rect.top + strokeWidth * 0.5f,
            rect.right - strokeWidth * 0.5f,
            rect.bottom - strokeWidth * 0.5f
        )
        canvas.drawRoundRect(tmpRect, cornerRadius, cornerRadius, borderPaint)
        borderPaint.shader = null
    }

    /**
     * Menggambar badge/pill kecil berlapis kaca untuk status material, TPS, atau tombol aktif.
     */
    fun drawGlassChip(
        canvas: Canvas,
        rect: RectF,
        accentColor: Int,
        filled: Boolean = false
    ) {
        if (rect.width() <= 0f || rect.height() <= 0f) return
        val r = rect.height() * 0.5f
        fillPaint.shader = null
        fillPaint.color = if (filled) withAlpha(accentColor, 0.24f) else withAlpha(accentColor, 0.12f)
        canvas.drawRoundRect(rect, r, r, fillPaint)

        borderPaint.shader = null
        borderPaint.strokeWidth = 1.4f
        borderPaint.color = withAlpha(accentColor, if (filled) 0.78f else 0.42f)
        canvas.drawRoundRect(rect, r, r, borderPaint)
    }

    /**
     * Memformat milidetik menjadi string timer kompetisi WCA ("00:14.82").
     */
    fun formatTimer(millis: Long): String {
        val safe = max(0L, millis)
        val centis = (safe % 1000L) / 10L
        val totalSeconds = safe / 1000L
        val seconds = totalSeconds % 60L
        val minutes = (totalSeconds / 60L) % 60L
        val hours = totalSeconds / 3600L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d.%02d", hours, minutes, seconds, centis)
        } else {
            String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, centis)
        }
    }
}
