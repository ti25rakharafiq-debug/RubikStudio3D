package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * ======================= KONVENSI ENGINE (AKUN 2) =======================
 * Sumbu dunia: +X kanan, +Y atas, +Z menghadap penonton (Front).
 * Indeks sisi / warna kubus: 0:+X(R) 1:-X(L) 2:+Y(U) 3:-Y(D) 4:+Z(F) 5:-Z(B).
 * faceColors CubieRenderData (kubik) = IntArray(6) ARGB, urutan lokal [+X,-X,+Y,-Y,+Z,-Z];
 * sisi tanpa stiker berisi Palette.BODY.
 * Notasi: "R" = putar searah jarum jam bila dilihat dari luar sisi R. "'" = berlawanan, "2" = 180.
 *   Awalan angka = lapisan ke-k dari sisi itu ("2R" = lapisan kedua dari R),
 *   "Rw" = 2 lapisan luar, "3Rw" = 3 lapisan luar, M mengikuti L, E mengikuti D, S mengikuti F.
 * animAngleRad pada buildRenderList = sudut putar fisik (kaidah tangan kanan) terhadap
 *   normal keluar sisi gerakan; nilai akhirnya = totalAngleRad(move) = -k * (pi/2).
 * ========================================================================
 */

/** Fungsi tambahan engine yang dipakai PuzzleController (diimplementasikan kedua engine). */
interface EngineExtras {
    /** Himpunan gerakan yang dipakai untuk mengacak (generator lengkap). */
    fun scrambleMoves(): List<MoveCommand>
    /** Mengubah label menjadi MoveCommand bila valid untuk puzzle ini, selain itu null. */
    fun moveFromLabel(label: String): MoveCommand?
    /** Sudut fisik total (rad) putaran gerakan ini, bertanda, terhadap normal keluar sumbu. */
    fun totalAngleRad(move: MoveCommand): Float
    /** Jumlah putaran dasar gerakan (1 atau 2) untuk menentukan durasi animasi. */
    fun turnsOf(move: MoveCommand): Int
}

// ----------------------------- Matematika internal -----------------------------

internal data class F3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: F3): F3 = F3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: F3): F3 = F3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float): F3 = F3(x * s, y * s, z * s)
    operator fun unaryMinus(): F3 = F3(-x, -y, -z)
    fun dot(o: F3): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: F3): F3 = F3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length(): Float = sqrt(dot(this))
    fun normalized(): F3 {
        val l = length()
        return if (l < 1e-9f) this else F3(x / l, y / l, z / l)
    }
    fun distSq(o: F3): Float {
        val dx = x - o.x
        val dy = y - o.y
        val dz = z - o.z
        return dx * dx + dy * dy + dz * dz
    }
    fun comp(axis: Int): Float = when (axis) { 0 -> x; 1 -> y; else -> z }

    companion object {
        val ZERO = F3(0f, 0f, 0f)
        val X = F3(1f, 0f, 0f)
        val Y = F3(0f, 1f, 0f)
        val Z = F3(0f, 0f, 1f)
        fun axisVec(axis: Int, sign: Int): F3 = when (axis) {
            0 -> F3(sign.toFloat(), 0f, 0f)
            1 -> F3(0f, sign.toFloat(), 0f)
            else -> F3(0f, 0f, sign.toFloat())
        }
    }
}

internal data class Q4(val x: Float, val y: Float, val z: Float, val w: Float) {
    /** Hasil kali Hamilton: (this * o) berarti terapkan o dulu, lalu this. */
    operator fun times(o: Q4): Q4 = Q4(
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z
    )

    fun conjugate(): Q4 = Q4(-x, -y, -z, w)

    fun normalized(): Q4 {
        val l = sqrt(x * x + y * y + z * z + w * w)
        return if (l < 1e-9f) IDENTITY else Q4(x / l, y / l, z / l, w / l)
    }

    fun rotate(v: F3): F3 {
        val qv = F3(x, y, z)
        val t = qv.cross(v) * 2f
        return v + t * w + qv.cross(t)
    }

    companion object {
        val IDENTITY = Q4(0f, 0f, 0f, 1f)

        fun fromAxisAngle(axis: F3, angle: Float): Q4 {
            val a = axis.normalized()
            val h = angle * 0.5f
            val s = sin(h)
            return Q4(a.x * s, a.y * s, a.z * s, cos(h))
        }

        /** Rotasi terpendek yang memetakan vektor satuan a ke vektor satuan b. */
        fun fromTo(a: F3, b: F3): Q4 {
            val d = a.dot(b)
            if (d > 0.999999f) return IDENTITY
            if (d < -0.999999f) {
                var ax = a.cross(F3.X)
                if (ax.length() < 1e-4f) ax = a.cross(F3.Y)
                ax = ax.normalized()
                return Q4(ax.x, ax.y, ax.z, 0f)
            }
            val c = a.cross(b)
            return Q4(c.x, c.y, c.z, 1f + d).normalized()
        }

        /** Matriks rotasi bilangan bulat 3x3 (baris-utama, vektor kolom) menjadi kuaternion. */
        fun fromMatrix(m: IntArray): Q4 {
            val m00 = m[0].toFloat(); val m01 = m[1].toFloat(); val m02 = m[2].toFloat()
            val m10 = m[3].toFloat(); val m11 = m[4].toFloat(); val m12 = m[5].toFloat()
            val m20 = m[6].toFloat(); val m21 = m[7].toFloat(); val m22 = m[8].toFloat()
            val tr = m00 + m11 + m22
            return if (tr > 0f) {
                val s = sqrt(tr + 1f) * 2f
                Q4((m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s, 0.25f * s)
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                Q4(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s)
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                Q4((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s)
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                Q4((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s)
            }
        }
    }
}

internal object Palette {
    val BODY: Int = 0xFF101114.toInt()
    val SILVER: Int = 0xFFC7CDD4.toInt()
    val CUBE: IntArray = intArrayOf(
        0xFFB71234.toInt(), // +X  R  merah
        0xFFFF5800.toInt(), // -X  L  oranye
        0xFFFFFFFF.toInt(), // +Y  U  putih
        0xFFFFD500.toInt(), // -Y  D  kuning
        0xFF009B48.toInt(), // +Z  F  hijau
        0xFF0046AD.toInt()  // -Z  B  biru
    )
}

internal object MoveLabels {
    /** Label gerakan kebalikan. "R" <-> "R'", sedangkan "R2" kebalikannya dirinya sendiri. */
    fun invertLabel(label: String): String = when {
        label.endsWith("2") -> label
        label.endsWith("'") -> label.dropLast(1)
        else -> label + "'"
    }

    /** Kunci keluarga gerakan (tanpa akhiran ' atau 2), dipakai untuk menghindari gerakan berulang saat mengacak. */
    fun familyKey(label: String): String {
        var s = label.removeSuffix("'")
        if (s.length > 1 && s.endsWith("2")) s = s.dropLast(1)
        return s
    }
}

/**
 * ============================ TITIK ADAPTASI KONTRAK AKUN 1 ============================
 * Semua ketergantungan pada tipe core yang tidak dijelaskan di spesifikasi ada di sini.
 * Asumsi:
 *   Vec3(x, y, z) dengan properti x, y, z (Float)        Quat(x, y, z, w) (Float)
 *   MoveCommand(label: String) dengan properti label       CubieRenderData(...) dengan nama parameter pada spesifikasi
 *   faceColors bertipe IntArray (ARGB)                     FinishMaterial & ControlMode adalah enum
 *   PuzzleStateSnapshot(puzzleType, isSolved, moveCount, elapsedMs, isInspecting,
 *       inspectionRemainingSec, isTimerRunning, queueSize, canUndo, canRedo, isAnimating)
 * Bila ada yang berbeda di Akun 1, cukup ubah objek ini.
 * =======================================================================================
 */
internal object CoreBridge {
    fun toF3(v: Vec3): F3 = F3(v.x, v.y, v.z)
    private fun vec(v: F3): Vec3 = Vec3(v.x, v.y, v.z)
    private fun quat(q: Q4): Quat = Quat(q.x, q.y, q.z, q.w)

    fun move(label: String): MoveCommand {
        val isPrime = label.endsWith("'")
        val isDouble = label.endsWith("2")
        val core = label.removeSuffix("'").removeSuffix("2")
        val isWide = core.endsWith("w") || (core.isNotEmpty() && core[0].isLowerCase())
        val base = core.removeSuffix("w").uppercase()
        val axis = when {
            base.startsWith("R") || base.startsWith("L") || base == "M" -> Vec3(1f, 0f, 0f)
            base.startsWith("U") || base.startsWith("D") || base == "E" -> Vec3(0f, 1f, 0f)
            else -> Vec3(0f, 0f, 1f)
        }
        val quarter = (Math.PI * 0.5).toFloat()
        val angleRad = when {
            isDouble -> Math.PI.toFloat()
            isPrime -> -quarter
            else -> quarter
        }
        return MoveCommand(
            label = label,
            axis = axis,
            layerPredicateId = 0,
            sliceIndex = 0,
            angleRad = angleRad,
            isWide = isWide
        )
    }

    fun labelOf(move: MoveCommand): String = move.label

    private fun argbToFaceColor(argb: Int): FaceColor {
        if (argb == 0) return FaceColor.CORE_DARK
        FaceColor.values().firstOrNull { it.argb == argb }?.let { return it }

        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        if (r < 0.16f && g < 0.16f && b < 0.16f) return FaceColor.CORE_DARK

        var best = FaceColor.WHITE
        var bestDist = Float.MAX_VALUE
        for (gem in FaceColor.GEMS) {
            val dr = r - gem.r
            val dg = g - gem.g
            val db = b - gem.b
            val d = dr * dr + dg * dg + db * db
            if (d < bestDist) {
                bestDist = d
                best = gem
            }
        }
        return best
    }

    fun render(
        id: Int, meshKey: String, pos: F3, rot: Q4, scale: F3, colors: IntArray, active: Boolean
    ): CubieRenderData = CubieRenderData(
        id = id,
        meshKey = meshKey,
        position = vec(pos),
        orientation = quat(rot),
        scale = vec(scale),
        faceColors = colors.map { argbToFaceColor(it) },
        isActiveSlice = active
    )

    fun defaultFinish(): FinishMaterial = FinishMaterial.values().first()
    fun defaultControlMode(): ControlMode = ControlMode.values().first()
    fun finishToken(f: FinishMaterial): String = f.toString()
    fun finishFromToken(s: String): FinishMaterial? = FinishMaterial.values().firstOrNull { it.toString() == s }
    fun modeToken(m: ControlMode): String = m.toString()
    fun modeFromToken(s: String): ControlMode? = ControlMode.values().firstOrNull { it.toString() == s }

    fun snapshot(
        type: PuzzleType, solved: Boolean, moves: Int, elapsedMs: Long, inspecting: Boolean,
        inspectionLeft: Float, timerRunning: Boolean, queueSize: Int, canUndo: Boolean,
        canRedo: Boolean, animating: Boolean,
        finish: FinishMaterial = defaultFinish(),
        cubies: List<CubieRenderData> = emptyList(),
        lastMoveLabel: String = ""
    ): PuzzleStateSnapshot = PuzzleStateSnapshot(
        puzzleType = type,
        finish = finish,
        cubies = cubies,
        activeTurn = null,
        moveCount = moves,
        isSolved = solved,
        elapsedMillis = elapsedMs,
        isInspecting = inspecting,
        inspectionRemainingSec = inspectionLeft.toInt(),
        canUndo = canUndo,
        canRedo = canRedo,
        lastMoveLabel = lastMoveLabel
    )
}

// ----------------------------- Matriks rotasi bilangan bulat -----------------------------

private val ID3: IntArray = intArrayOf(1, 0, 0, 0, 1, 0, 0, 0, 1)

/** Rotasi +90 derajat (tangan kanan) terhadap sumbu +X, +Y, +Z. */
private val QUARTER: Array<IntArray> = arrayOf(
    intArrayOf(1, 0, 0, 0, 0, -1, 0, 1, 0),
    intArrayOf(0, 0, 1, 0, 1, 0, -1, 0, 0),
    intArrayOf(0, -1, 0, 1, 0, 0, 0, 0, 1)
)

private fun matMul(a: IntArray, b: IntArray): IntArray {
    val r = IntArray(9)
    for (i in 0..2) for (j in 0..2) {
        var s = 0
        for (k in 0..2) s += a[i * 3 + k] * b[k * 3 + j]
        r[i * 3 + j] = s
    }
    return r
}

private fun axisMatrix(axis: Int, steps: Int): IntArray {
    var m = ID3
    repeat(steps) { m = matMul(QUARTER[axis], m) }
    return m
}

private fun transpose(a: IntArray): IntArray =
    intArrayOf(a[0], a[3], a[6], a[1], a[4], a[7], a[2], a[5], a[8])

private fun isRotationMatrix(r: IntArray): Boolean {
    for (v in r) if (v < -1 || v > 1) return false
    if (!matMul(r, transpose(r)).contentEquals(ID3)) return false
    val det = r[0] * (r[4] * r[8] - r[5] * r[7]) -
        r[1] * (r[3] * r[8] - r[5] * r[6]) +
        r[2] * (r[3] * r[7] - r[4] * r[6])
    return det == 1
}

private val POS_LETTER = charArrayOf('R', 'U', 'F')
private val NEG_LETTER = charArrayOf('L', 'D', 'B')

// ================================= ENGINE KUBIK =================================

class CubicPuzzleEngine(override val puzzleType: PuzzleType) : PuzzleEngine, EngineExtras {

    private val n: Int = when (puzzleType) {
        PuzzleType.CUBE_2X2 -> 2
        PuzzleType.CUBE_3X3, PuzzleType.MIRROR_3X3, PuzzleType.WINDMILL_3X3, PuzzleType.SPHERE_3X3 -> 3
        PuzzleType.CUBE_4X4 -> 4
        PuzzleType.CUBE_5X5 -> 5
        PuzzleType.CUBE_6X6 -> 6
        else -> throw IllegalArgumentException("CubicPuzzleEngine tidak mendukung $puzzleType")
    }

    private val isMirror: Boolean = puzzleType == PuzzleType.MIRROR_3X3

    private val meshKey: String = when (puzzleType) {
        PuzzleType.WINDMILL_3X3 -> "WINDMILL_WEDGE"
        PuzzleType.SPHERE_3X3 -> "SPHERE_PATCH"
        else -> "CUBE_BEVEL"
    }

    /** Ketebalan tiap lapisan per sumbu. Kubus biasa = 1; Mirror = ketebalan tak seragam dengan total tetap 3. */
    private val thick: Array<FloatArray> = Array(3) { axis ->
        if (!isMirror) {
            FloatArray(n) { 1f }
        } else {
            val base = when (axis) {
                0 -> floatArrayOf(0.65f, 1.0f, 1.38f)
                1 -> floatArrayOf(1.38f, 0.65f, 1.0f)
                else -> floatArrayOf(1.0f, 1.38f, 0.65f)
            }
            val sum = base[0] + base[1] + base[2]
            FloatArray(3) { base[it] * 3f / sum }
        }
    }

    /** Pusat slot per indeks lapisan, ditumpuk dari akumulasi ketebalan, dipusatkan di nol. */
    private val centers: Array<FloatArray> = Array(3) { axis ->
        val t = thick[axis]
        var total = 0f
        for (v in t) total += v
        var acc = 0f
        FloatArray(n) { i ->
            val c = acc + t[i] * 0.5f - total * 0.5f
            acc += t[i]
            c
        }
    }

    private class Cubie(
        val id: Int,
        val hx: Int, val hy: Int, val hz: Int,
        val stickers: IntArray,
        val scale: F3,
        val colors: IntArray
    ) {
        var ix: Int = hx
        var iy: Int = hy
        var iz: Int = hz
        var rot: IntArray = ID3.copyOf()
    }

    private class CubicMove(
        val label: String,
        val axis: Int,
        val sign: Int,
        val depthFrom: Int,
        val depthTo: Int,
        val quarter: Int
    )

    private val cubies: List<Cubie> = buildCubies()

    private fun buildCubies(): List<Cubie> {
        val list = ArrayList<Cubie>()
        for (hx in 0 until n) for (hy in 0 until n) for (hz in 0 until n) {
            // Cubie interior tersembunyi (N >= 3) dilewati demi performa.
            if (n >= 3 && hx in 1..(n - 2) && hy in 1..(n - 2) && hz in 1..(n - 2)) continue
            val st = intArrayOf(-1, -1, -1, -1, -1, -1)
            if (hx == n - 1) st[0] = 0
            if (hx == 0) st[1] = 1
            if (hy == n - 1) st[2] = 2
            if (hy == 0) st[3] = 3
            if (hz == n - 1) st[4] = 4
            if (hz == 0) st[5] = 5
            val colors = IntArray(6) { f ->
                if (st[f] < 0) Palette.BODY else if (isMirror) Palette.SILVER else Palette.CUBE[st[f]]
            }
            val scale = F3(thick[0][hx], thick[1][hy], thick[2][hz])
            list.add(Cubie(list.size, hx, hy, hz, st, scale, colors))
        }
        return list
    }

    // ------------------------------ Parsing notasi ------------------------------

    private val parseCache = HashMap<String, CubicMove?>()

    private fun parse(label: String): CubicMove? {
        if (parseCache.containsKey(label)) return parseCache[label]
        val m = parseUncached(label)
        parseCache[label] = m
        return m
    }

    private fun parseUncached(raw: String): CubicMove? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        var k = 1
        if (s.endsWith("2'") || s.endsWith("'2")) {
            k = 2
            s = s.substring(0, s.length - 2)
        } else if (s.endsWith("'")) {
            k = -1
            s = s.substring(0, s.length - 1)
        } else if (s.endsWith("2")) {
            k = 2
            s = s.substring(0, s.length - 1)
        }
        var i = 0
        while (i < s.length && s[i].isDigit()) i++
        var prefix = 0
        if (i > 0) {
            val p = s.substring(0, i).toIntOrNull() ?: return null
            prefix = p
        }
        val rest = s.substring(i)
        if (rest.isEmpty() || rest.length > 2) return null
        val wide = rest.length == 2
        if (wide && rest[1] != 'w') return null
        val ch = rest[0]
        val ax: Int
        val sg: Int
        var isSlice = false
        when (ch) {
            'R' -> { ax = 0; sg = 1 }
            'L' -> { ax = 0; sg = -1 }
            'U' -> { ax = 1; sg = 1 }
            'D' -> { ax = 1; sg = -1 }
            'F' -> { ax = 2; sg = 1 }
            'B' -> { ax = 2; sg = -1 }
            'M' -> { ax = 0; sg = -1; isSlice = true }
            'E' -> { ax = 1; sg = -1; isSlice = true }
            'S' -> { ax = 2; sg = 1; isSlice = true }
            else -> return null
        }
        val from: Int
        val to: Int
        if (isSlice) {
            if (n < 3 || n % 2 == 0 || wide || prefix != 0) return null
            from = (n - 1) / 2
            to = from
        } else if (wide) {
            if (n < 3) return null
            val cnt = if (prefix == 0) 2 else prefix
            if (cnt < 1 || cnt > n - 1) return null
            from = 0
            to = cnt - 1
        } else {
            val d = if (prefix == 0) 1 else prefix
            if (d < 1 || d > n) return null
            from = d - 1
            to = d - 1
        }
        return CubicMove(raw.trim(), ax, sg, from, to, k)
    }

    private fun coordOf(c: Cubie, axis: Int): Int = when (axis) { 0 -> c.ix; 1 -> c.iy; else -> c.iz }

    private fun inLayer(c: Cubie, mv: CubicMove): Boolean {
        val coord = coordOf(c, mv.axis)
        val depth = if (mv.sign > 0) n - 1 - coord else coord
        return depth >= mv.depthFrom && depth <= mv.depthTo
    }

    private fun slotPosition(c: Cubie): F3 = F3(centers[0][c.ix], centers[1][c.iy], centers[2][c.iz])

    // ------------------------------ Kontrak PuzzleEngine ------------------------------

    override fun reset() {
        for (c in cubies) {
            c.ix = c.hx
            c.iy = c.hy
            c.iz = c.hz
            c.rot = ID3.copyOf()
        }
    }

    override fun getAvailableMoves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        for (f in "UDLRFB") {
            out.add(CoreBridge.move("$f"))
            out.add(CoreBridge.move("$f'"))
            out.add(CoreBridge.move("${f}2"))
        }
        if (n >= 3 && n % 2 == 1) {
            for (m in listOf("M", "M'", "E", "E'", "S", "S'")) out.add(CoreBridge.move(m))
        }
        if (n >= 4) {
            for (m in listOf("Rw", "Rw'", "Lw", "Lw'", "Uw", "Uw'")) out.add(CoreBridge.move(m))
        }
        return out
    }

    override fun matchesSlice(cubieIndex: Int, move: MoveCommand): Boolean {
        val c = cubies.getOrNull(cubieIndex) ?: return false
        val mv = parse(CoreBridge.labelOf(move)) ?: return false
        return inLayer(c, mv)
    }

    override fun applyInstantMove(move: MoveCommand) {
        val mv = parse(CoreBridge.labelOf(move)) ?: return
        val steps = (((-mv.sign * mv.quarter) % 4) + 4) % 4
        if (steps == 0) return
        val r = axisMatrix(mv.axis, steps)
        for (c in cubies) {
            if (!inLayer(c, mv)) continue
            val dx = 2 * c.ix - (n - 1)
            val dy = 2 * c.iy - (n - 1)
            val dz = 2 * c.iz - (n - 1)
            val nx = r[0] * dx + r[1] * dy + r[2] * dz
            val ny = r[3] * dx + r[4] * dy + r[5] * dz
            val nz = r[6] * dx + r[7] * dy + r[8] * dz
            c.ix = (nx + n - 1) / 2
            c.iy = (ny + n - 1) / 2
            c.iz = (nz + n - 1) / 2
            c.rot = matMul(r, c.rot)
        }
    }

    override fun buildRenderList(activeMove: MoveCommand?, animAngleRad: Float): List<CubieRenderData> {
        val mv = if (activeMove != null) parse(CoreBridge.labelOf(activeMove)) else null
        val q = if (mv != null) Q4.fromAxisAngle(F3.axisVec(mv.axis, mv.sign), animAngleRad) else null
        val out = ArrayList<CubieRenderData>(cubies.size)
        for (c in cubies) {
            var pos = slotPosition(c)
            var rot = Q4.fromMatrix(c.rot)
            var active = false
            if (mv != null && q != null && inLayer(c, mv)) {
                pos = q.rotate(pos)
                rot = (q * rot).normalized()
                active = true
            }
            out.add(CoreBridge.render(c.id, meshKey, pos, rot, c.scale, c.colors, active))
        }
        return out
    }

    override fun checkSolved(): Boolean {
        if (isMirror) {
            // Mirror: selesai bila setiap cubie mengisi slotnya dengan dimensi pas (kembali menjadi kubus sempurna).
            for (c in cubies) {
                val r = c.rot
                for (a in 0..2) {
                    val ext = abs(r[a * 3]).toFloat() * c.scale.x +
                        abs(r[a * 3 + 1]).toFloat() * c.scale.y +
                        abs(r[a * 3 + 2]).toFloat() * c.scale.z
                    val slot = thick[a][coordOf(c, a)]
                    if (abs(ext - slot) > 1e-3f) return false
                }
            }
            return true
        }
        // Kubus biasa: tiap sisi luar dunia harus seragam, terlepas dari orientasi total kubus.
        val faceColor = IntArray(6) { -1 }
        for (c in cubies) {
            for (f in 0..5) {
                val col = c.stickers[f]
                if (col < 0) continue
                val a = f / 2
                val sgn = if (f % 2 == 0) 1 else -1
                val vx = c.rot[a] * sgn
                val vy = c.rot[3 + a] * sgn
                val vz = c.rot[6 + a] * sgn
                val wface = when {
                    vx > 0 -> 0
                    vx < 0 -> 1
                    vy > 0 -> 2
                    vy < 0 -> 3
                    vz > 0 -> 4
                    else -> 5
                }
                if (faceColor[wface] == -1) faceColor[wface] = col
                else if (faceColor[wface] != col) return false
            }
        }
        return true
    }

    // ------------------------------ Swipe ------------------------------

    private fun dominantAxis(v: F3): Int {
        val ax = abs(v.x)
        val ay = abs(v.y)
        val az = abs(v.z)
        return if (ax >= ay && ax >= az) 0 else if (ay >= az) 1 else 2
    }

    private fun suffixOf(k: Int): String = when (k) { 1 -> ""; -1 -> "'"; else -> "2" }

    /**
     * Membuat label gerakan untuk lapisan pada kedalaman [depth] dari sisi positif sumbu [axis].
     * [kPos] = putaran seperempat searah jarum jam bila dilihat dari sisi positif (+1, -1, atau 2).
     */
    private fun labelFor(axis: Int, depth: Int, kPos: Int): String {
        val fromNeg = n - 1 - depth
        if (depth == 0) return "${POS_LETTER[axis]}${suffixOf(kPos)}"
        if (fromNeg == 0) return "${NEG_LETTER[axis]}${suffixOf(-kPos)}"
        if (n % 2 == 1 && depth == (n - 1) / 2) {
            return when (axis) {
                0 -> "M${suffixOf(-kPos)}"   // M mengikuti arah L
                1 -> "E${suffixOf(-kPos)}"   // E mengikuti arah D
                else -> "S${suffixOf(kPos)}" // S mengikuti arah F
            }
        }
        return if (depth <= fromNeg) {
            "${depth + 1}${POS_LETTER[axis]}${suffixOf(kPos)}"
        } else {
            "${fromNeg + 1}${NEG_LETTER[axis]}${suffixOf(-kPos)}"
        }
    }

    override fun resolveSwipeMove(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): MoveCommand? {
        val c = cubies.getOrNull(cubieId) ?: return null
        val nrm = CoreBridge.toF3(faceNormal)
        val sw = CoreBridge.toF3(worldSwipeDir)
        if (nrm.length() < 1e-6f) return null

        // Sumbu & arah normal sisi yang disentuh.
        val na = dominantAxis(nrm)
        val nSign = if (nrm.comp(na) >= 0f) 1 else -1
        val coord = coordOf(c, na)
        if (nSign > 0 && coord != n - 1) return null
        if (nSign < 0 && coord != 0) return null

        // Proyeksikan swipe ke bidang sisi, lalu pilih salah satu dari dua sumbu ortogonal.
        val nUnit = F3.axisVec(na, nSign)
        val tang = sw - nUnit * sw.dot(nUnit)
        var bestAxis = -1
        var bestAbs = 0f
        var bestSign = 1
        for (a in 0..2) {
            if (a == na) continue
            val comp = tang.comp(a)
            if (abs(comp) > bestAbs) {
                bestAbs = abs(comp)
                bestAxis = a
                bestSign = if (comp >= 0f) 1 else -1
            }
        }
        if (bestAxis < 0 || bestAbs < 1e-4f) return null

        // Sumbu putar r = normal x arah swipe (titik yang disentuh bergerak searah swipe).
        val dVec = F3.axisVec(bestAxis, bestSign)
        val r = nUnit.cross(dVec)
        val rAxis = dominantAxis(r)
        val rSign = if (r.comp(rAxis) > 0f) 1 else -1

        // Putaran +90 (tangan kanan) terhadap +sumbu = berlawanan arah jarum jam dari sisi positif => kPos = -1.
        val kPos = -rSign
        val depthFromPos = n - 1 - coordOf(c, rAxis)
        return CoreBridge.move(labelFor(rAxis, depthFromPos, kPos))
    }

    // ------------------------------ Serialisasi ------------------------------

    override fun serializeState(): String {
        val sb = StringBuilder()
        sb.append("CUBIC;").append(puzzleType.name).append(';').append(cubies.size)
        for (c in cubies) {
            sb.append(';').append(c.id).append(',').append(c.ix).append(',').append(c.iy).append(',').append(c.iz)
            for (v in c.rot) sb.append(',').append(v)
        }
        return sb.toString()
    }

    override fun restoreState(raw: String): Boolean {
        try {
            val parts = raw.trim().split(';')
            if (parts.size != cubies.size + 3) return false
            if (parts[0] != "CUBIC" || parts[1] != puzzleType.name) return false
            if (parts[2].toInt() != cubies.size) return false
            val nx = IntArray(cubies.size)
            val ny = IntArray(cubies.size)
            val nz = IntArray(cubies.size)
            val nr = ArrayList<IntArray>(cubies.size)
            val seen = HashSet<Int>()
            for (k in cubies.indices) {
                val f = parts[k + 3].split(',')
                if (f.size != 13) return false
                if (f[0].toInt() != k) return false
                val x = f[1].toInt()
                val y = f[2].toInt()
                val z = f[3].toInt()
                if (x !in 0 until n || y !in 0 until n || z !in 0 until n) return false
                if (n >= 3 && x in 1..(n - 2) && y in 1..(n - 2) && z in 1..(n - 2)) return false
                if (!seen.add((x * n + y) * n + z)) return false
                val m = IntArray(9) { f[4 + it].toInt() }
                if (!isRotationMatrix(m)) return false
                nx[k] = x
                ny[k] = y
                nz[k] = z
                nr.add(m)
            }
            for (k in cubies.indices) {
                val c = cubies[k]
                c.ix = nx[k]
                c.iy = ny[k]
                c.iz = nz[k]
                c.rot = nr[k]
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    // ------------------------------ EngineExtras ------------------------------

    override fun scrambleMoves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        for (axis in 0..2) for (depth in 0 until n) for (k in intArrayOf(1, -1, 2)) {
            out.add(CoreBridge.move(labelFor(axis, depth, k)))
        }
        return out
    }

    override fun moveFromLabel(label: String): MoveCommand? {
        val mv = parse(label) ?: return null
        return CoreBridge.move(mv.label)
    }

    override fun totalAngleRad(move: MoveCommand): Float {
        val mv = parse(CoreBridge.labelOf(move)) ?: return 0f
        return -mv.quarter.toFloat() * (Math.PI.toFloat() * 0.5f)
    }

    override fun turnsOf(move: MoveCommand): Int {
        val mv = parse(CoreBridge.labelOf(move)) ?: return 1
        return abs(mv.quarter)
    }
}
