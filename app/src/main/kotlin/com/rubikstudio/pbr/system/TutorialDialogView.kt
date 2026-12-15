package com.rubikstudio.pbr.system

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min

/**
 * Overlay tutorial glassmorphic 3 halaman, dibangun murni dari kode (tanpa XML/drawable).
 *
 * Pemakaian:
 *   TutorialDialogView.showIfNeeded(rootFrameLayout, statsRepository) { /* dialog selesai */ }
 * Pada onBackPressed Activity: if (tutorialView.handleBackPress()) return
 */
class TutorialDialogView(
    context: Context,
    private val repository: SaveStatsRepository,
    private val onFinished: (() -> Unit)? = null
) : FrameLayout(context) {

    private class Page(val title: String, val items: List<Pair<String, String>>)

    private val pages: List<Page> = listOf(
        Page(
            "Kontrol 360° & Sentuh Langsung",
            listOf(
                "Orbit Kamera 360°" to
                    "Geser satu jari pada area kosong di luar kubus untuk memutar sudut pandang ke segala arah.",
                "Zoom Cubit" to
                    "Cubit dua jari untuk memperbesar atau memperkecil tampilan puzzle hingga ke detail setiap cubit.",
                "Geser Langsung" to
                    "Sentuh stiker pada Rubik lalu geser searah putaran yang diinginkan. Lapisan akan mengunci ke grid dengan klik magnetik dan getaran halus."
            )
        ),
        Page(
            "Mode Keypad Notasi & Solver",
            listOf(
                "Notasi Dasar" to
                    "R memutar sisi kanan searah jarum jam 90°, R' berlawanan arah jarum jam, dan R2 memutar 180°. Huruf lain: U, D, L, F, B.",
                "M & Rw" to
                    "M memutar lapisan tengah (searah L), sedangkan Rw memutar dua lapisan kanan sekaligus.",
                "Acak Otomatis" to
                    "Tekan tombol Acak untuk mengacak puzzle dengan rangkaian langkah acak yang diiringi bunyi klik cepat.",
                "Hint Langkah Demi Langkah" to
                    "Minta Hint untuk melihat langkah solusi berikutnya satu per satu sampai puzzle selesai."
            )
        ),
        Page(
            "Koleksi 12 Rubik & Material PBR",
            listOf(
                "Ganti Puzzle" to
                    "Pilih puzzle dari 2×2 hingga 6×6, Mirror Cube, Pyraminx, Megaminx, dan koleksi lainnya lewat pemilih puzzle.",
                "Material PBR" to
                    "Ganti tema kaca, logam, dan finish lain untuk mengubah pantulan, kilau, dan kesan permukaan puzzle."
            )
        )
    )

    private var pageIndex = 0
    private var finished = false

    private val card = LinearLayout(context)
    private val dotsRow = LinearLayout(context)
    private val dots = ArrayList<View>()
    private val contentGroup = LinearLayout(context)
    private val titleView = TextView(context)
    private val bodyView = TextView(context)
    private val scroll = CappedScrollView(context)
    private val skipButton = TextView(context)
    private val nextButton = TextView(context)

    init {
        setBackgroundColor(COLOR_SCRIM)
        isClickable = true
        isFocusable = true
        elevation = dp(32).toFloat()
        buildCard()
        renderPage()
    }

    // ------------------------------------------------------------------
    // API publik
    // ------------------------------------------------------------------

    /** Menambahkan overlay ke [container] dengan animasi fade-in. */
    fun show(container: ViewGroup) {
        if (parent != null) return
        alpha = 0f
        container.addView(this, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        animate().alpha(1f).setDuration(220L).start()
    }

    /** Menutup overlay dengan animasi fade-out dan melepasnya dari parent. */
    fun dismiss() {
        if (parent == null) return
        animate().alpha(0f).setDuration(180L).withEndAction {
            try {
                (parent as? ViewGroup)?.removeView(this@TutorialDialogView)
            } catch (ignored: Throwable) {
            }
        }.start()
    }

    /** Mengembalikan true jika tombol Back dikonsumsi oleh dialog. */
    fun handleBackPress(): Boolean {
        if (parent == null || finished) return false
        if (pageIndex > 0) {
            goTo(pageIndex - 1)
        } else {
            finishTutorial()
        }
        return true
    }

    // ------------------------------------------------------------------
    // Konstruksi UI
    // ------------------------------------------------------------------

    private fun buildCard() {
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(22), dp(22), dp(22), dp(14))
        card.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(COLOR_CARD_TOP, COLOR_CARD_BOTTOM)
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(28).toFloat()
            setStroke(dp(1), COLOR_STROKE)
        }
        card.elevation = dp(16).toFloat()

        // Indikator halaman
        dotsRow.orientation = LinearLayout.HORIZONTAL
        dotsRow.gravity = Gravity.CENTER
        for (i in pages.indices) {
            val dot = View(context)
            val lp = LinearLayout.LayoutParams(dp(8), dp(8))
            lp.leftMargin = dp(4)
            lp.rightMargin = dp(4)
            dotsRow.addView(dot, lp)
            dots.add(dot)
        }
        card.addView(
            dotsRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Konten (judul + isi) yang dianimasikan saat pindah halaman
        contentGroup.orientation = LinearLayout.VERTICAL

        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        titleView.setTextColor(COLOR_TEXT_PRIMARY)
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        val titleLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        titleLp.topMargin = dp(16)
        contentGroup.addView(titleView, titleLp)

        bodyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        bodyView.setTextColor(COLOR_TEXT_BODY)
        bodyView.setLineSpacing(dp(3).toFloat(), 1f)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(
            bodyView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        val scrollLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        scrollLp.topMargin = dp(12)
        contentGroup.addView(scroll, scrollLp)

        card.addView(
            contentGroup,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Baris tombol
        val buttonsRow = LinearLayout(context)
        buttonsRow.orientation = LinearLayout.HORIZONTAL
        buttonsRow.gravity = Gravity.CENTER_VERTICAL

        skipButton.text = "Lewati"
        skipButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        skipButton.setTextColor(COLOR_TEXT_MUTED)
        skipButton.gravity = Gravity.CENTER
        skipButton.minHeight = dp(44)
        skipButton.setPadding(dp(14), dp(10), dp(14), dp(10))
        skipButton.isClickable = true
        skipButton.setOnClickListener { finishTutorial() }
        buttonsRow.addView(
            skipButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val spacer = View(context)
        buttonsRow.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))

        nextButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        nextButton.setTextColor(COLOR_BUTTON_TEXT)
        nextButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        nextButton.gravity = Gravity.CENTER
        nextButton.minHeight = dp(44)
        nextButton.setPadding(dp(24), dp(10), dp(24), dp(10))
        nextButton.background = pill(COLOR_ACCENT, 22)
        nextButton.isClickable = true
        nextButton.setOnClickListener {
            if (pageIndex >= pages.lastIndex) finishTutorial() else goTo(pageIndex + 1)
        }
        buttonsRow.addView(
            nextButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val buttonsLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        buttonsLp.topMargin = dp(18)
        card.addView(buttonsRow, buttonsLp)

        val cardLp = FrameLayout.LayoutParams(dp(340), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        addView(card, cardLp)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val target = min(w - dp(40), dp(420))
        val lp = card.layoutParams as? FrameLayout.LayoutParams ?: return
        if (target > 0 && lp.width != target) {
            lp.width = target
            card.layoutParams = lp
        }
    }

    // ------------------------------------------------------------------
    // Logika halaman
    // ------------------------------------------------------------------

    private fun goTo(index: Int) {
        if (index !in pages.indices || index == pageIndex) return
        pageIndex = index
        contentGroup.animate().cancel()
        contentGroup.alpha = 0f
        renderPage()
        contentGroup.animate().alpha(1f).setDuration(160L).start()
    }

    private fun renderPage() {
        val page = pages[pageIndex]
        titleView.text = page.title
        bodyView.text = buildBody(page)
        scroll.scrollTo(0, 0)

        for (i in dots.indices) {
            val dot = dots[i]
            val active = i == pageIndex
            val lp = dot.layoutParams as LinearLayout.LayoutParams
            lp.width = if (active) dp(22) else dp(8)
            dot.layoutParams = lp
            dot.background = pill(if (active) COLOR_ACCENT else COLOR_DOT_OFF, 4)
        }

        val last = pageIndex == pages.lastIndex
        nextButton.text = if (last) "Mulai Bermain" else "Lanjut"
        skipButton.visibility = if (last) View.INVISIBLE else View.VISIBLE
    }

    private fun buildBody(page: Page): CharSequence {
        val sb = SpannableStringBuilder()
        for (i in page.items.indices) {
            if (i > 0) sb.append("\n\n")
            val start = sb.length
            sb.append(page.items[i].first)
            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(ForegroundColorSpan(COLOR_ACCENT), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.append("\n")
            sb.append(page.items[i].second)
        }
        return sb
    }

    private fun finishTutorial() {
        if (finished) return
        finished = true
        try {
            repository.setFirstLaunchTutorialDone(true)
        } catch (ignored: Throwable) {
        }
        dismiss()
        try {
            onFinished?.invoke()
        } catch (ignored: Throwable) {
        }
    }

    // ------------------------------------------------------------------
    // Utilitas
    // ------------------------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun pill(color: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }
    }

    /** ScrollView yang tingginya dibatasi 45% layar agar kartu tidak pernah melebihi layar. */
    private class CappedScrollView(context: Context) : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val cap = (resources.displayMetrics.heightPixels * 0.45f).toInt()
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
        }
    }

    companion object {
        private val COLOR_SCRIM = Color.parseColor("#B3060A14")
        private val COLOR_CARD_TOP = Color.parseColor("#E61F2A40")
        private val COLOR_CARD_BOTTOM = Color.parseColor("#E610172A")
        private val COLOR_STROKE = Color.parseColor("#40FFFFFF")
        private val COLOR_ACCENT = Color.parseColor("#7FE0FF")
        private val COLOR_DOT_OFF = Color.parseColor("#40FFFFFF")
        private val COLOR_TEXT_PRIMARY = Color.parseColor("#FFFFFF")
        private val COLOR_TEXT_BODY = Color.parseColor("#D5DEEC")
        private val COLOR_TEXT_MUTED = Color.parseColor("#9FB0C8")
        private val COLOR_BUTTON_TEXT = Color.parseColor("#0B1220")

        /**
         * Menampilkan tutorial hanya jika belum pernah diselesaikan.
         * Mengembalikan true jika dialog ditampilkan.
         */
        fun showIfNeeded(
            container: ViewGroup,
            repository: SaveStatsRepository,
            onFinished: (() -> Unit)? = null
        ): Boolean {
            return try {
                if (repository.isFirstLaunchTutorialDone()) {
                    false
                } else {
                    TutorialDialogView(container.context, repository, onFinished).show(container)
                    true
                }
            } catch (ignored: Throwable) {
                false
            }
        }
    }
}
