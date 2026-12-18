package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// ----------------------- Matematika bilangan bulat (privat file ini) -----------------------

private val EXT_ID3: IntArray = intArrayOf(1, 0, 0, 0, 1, 0, 0, 0, 1)

private val EXT_QUARTER: Array<IntArray> = arrayOf(
    intArrayOf(1, 0, 0, 0, 0, -1, 0, 1, 0),
    intArrayOf(0, 0, 1, 0, 1, 0, -1, 0, 0),
    intArrayOf(0, -1, 0, 1, 0, 0, 0, 0, 1)
)

private val EXT_POS_LETTER: CharArray = charArrayOf('R', 'U', 'F')
private val EXT_NEG_LETTER: CharArray = charArrayOf('L', 'D', 'B')

/** Rusuk kubus 1x1x1 (unit dunia; 1 unit = 1 lapisan kubus 3x3). */
private const val EXT_SINGLE_EDGE: Float = 2.0f

/** Ketebalan sumbu Y keping 2x2x1 (proporsional ~0.5 terhadap sisi 1). */
private const val EXT_DOMINO_THICKNESS: Float = 0.50f

/** Jumlah lapisan 7x7x7. */
private const val EXT_BIG_N: Int = 7

private fun extMatMul(a: IntArray, b: IntArray): IntArray {
    val r = IntArray(9)
    for (i in 0..2) for (j in 0..2) {
        var s = 0
        for (k in 0..2) s += a[i * 3 + k] * b[k * 3 + j]
        r[i * 3 + j] = s
    }
    return r
}

private fun extAxisMatrix(axis: Int, steps: Int): IntArray {
    var m = EXT_ID3
    repeat(steps) { m = extMatMul(EXT_QUARTER[axis], m) }
    return m
}

private fun extTranspose(a: IntArray): IntArray =
    intArrayOf(a[0], a[3], a[6], a[1], a[4], a[7], a[2], a[5], a[8])

private fun extIsRotation(r: IntArray): Boolean {
    for (v in r) if (v < -1 || v > 1) return false
    if (!extMatMul(r, extTranspose(r)).contentEquals(EXT_ID3)) return false
    val det = r[0] * (r[4] * r[8] - r[5] * r[7]) -
        r[1] * (r[3] * r[8] - r[5] * r[6]) +
        r[2] * (r[3] * r[7] - r[4] * r[6])
    return det == 1
}

/**
 * Engine kubik ekstensi (Akun 3): 1x1x1, 2x2x1 (Floppy Domino) dan 7x7x7.
 *
 * Semua gerakan adalah rotasi kaku (rigid-body) satu lapisan terhadap pusat puzzle:
 * tanpa interpolasi geser, jadi tidak ada keping yang meluncur/menembus keping lain.
 * 7x7x7 hanya membuat 7^3 - 5^3 = 218 keping permukaan (125 keping interior tersembunyi dilewati).
 */
class ExtCubicPuzzleEngine(val type: PuzzleType) : PuzzleEngine, EngineExtras {

    override val puzzleType: PuzzleType
        get() = type

    private enum class Kind { SINGLE, DOMINO, BIG }

    private val kind: Kind = when (type) {
        PuzzleType.PUZZLE_1X1 -> Kind.SINGLE
        PuzzleType.PUZZLE_2X2X1 -> Kind.DOMINO
        PuzzleType.PUZZLE_7X7 -> Kind.BIG
        else -> throw IllegalArgumentException("ExtCubicPuzzleEngine tidak mendukung $type")
    }

    /** Jumlah lapisan per sumbu (X, Y, Z). */
    private val dim: IntArray = when (kind) {
        Kind.SINGLE -> intArrayOf(1, 1, 1)
        Kind.DOMINO -> intArrayOf(2, 1, 2)
        Kind.BIG -> intArrayOf(EXT_BIG_N, EXT_BIG_N, EXT_BIG_N)
    }

    private val thick: Array<FloatArray> = Array(3) { axis ->
        when (kind) {
            Kind.SINGLE -> floatArrayOf(EXT_SINGLE_EDGE)
            Kind.DOMINO -> if (axis == 1) floatArrayOf(EXT_DOMINO_THICKNESS) else floatArrayOf(1f, 1f)
            Kind.BIG -> FloatArray(EXT_BIG_N) { 1f }
        }
    }

    private val centers: Array<FloatArray> = Array(3) { axis ->
        val t = thick[axis]
        var total = 0f
        for (v in t) total += v
        var acc = 0f
        FloatArray(t.size) { i ->
            val c = -total * 0.5f + acc + t[i] * 0.5f
            acc += t[i]
            c
        }
    }

    private val gap: Float = when (kind) {
        Kind.SINGLE -> 0f
        Kind.DOMINO -> 0.045f
        Kind.BIG -> 0.030f
    }

    private class Cubie(
        val id: Int,
        val hx: Int, val hy: Int, val hz: Int,
        val stickers: IntArray,
        val size: F3,
        val renderScale: F3,
        val colors: IntArray,
        val meshKey: String
    ) {
        var ix: Int = hx
        var iy: Int = hy
        var iz: Int = hz
        var rot: IntArray = EXT_ID3.copyOf()
    }

    private class ExtMove(
        val label: String,
        val axis: Int,
        val sign: Int,
        val depthFrom: Int,
        val depthTo: Int,
        val quarter: Int,
        val wide: Boolean
    )

    private val cubies: List<Cubie> = buildCubies()

    private fun isHiddenInterior(hx: Int, hy: Int, hz: Int): Boolean =
        kind == Kind.BIG &&
            hx in 1..(dim[0] - 2) && hy in 1..(dim[1] - 2) && hz in 1..(dim[2] - 2)

    private fun pct(v: Float): Int = (v * 100f).roundToInt()

    private fun buildCubies(): List<Cubie> {
        val list = ArrayList<Cubie>()
        for (hx in 0 until dim[0]) for (hy in 0 until dim[1]) for (hz in 0 until dim[2]) {
            if (isHiddenInterior(hx, hy, hz)) continue
            val h = intArrayOf(hx, hy, hz)
            val st = intArrayOf(-1, -1, -1, -1, -1, -1)
            for (a in 0..2) {
                if (h[a] == dim[a] - 1) st[a * 2] = a * 2
                if (h[a] == 0) st[a * 2 + 1] = a * 2 + 1
            }
            val colors = IntArray(6) { f -> if (st[f] < 0) Palette.BODY else Palette.CUBE[st[f]] }
            val size = F3(thick[0][hx], thick[1][hy], thick[2][hz])
            val key: String
            val rs: F3
            if (kind == Kind.DOMINO) {
                key = "BOX_BEVEL_${pct(size.x)}_${pct(size.y)}_${pct(size.z)}"
                rs = F3(
                    max(0.05f, (size.x - gap) / size.x),
                    max(0.05f, (size.y - gap) / size.y),
                    max(0.05f, (size.z - gap) / size.z)
                )
            } else {
                key = "CUBE_BEVEL"
                rs = F3(
                    max(0.05f, size.x - gap),
                    max(0.05f, size.y - gap),
                    max(0.05f, size.z - gap)
                )
            }
            list.add(Cubie(list.size, hx, hy, hz, st, size, rs, colors, key))
        }
        return list
    }

    // ------------------------------ Parsing notasi ------------------------------

    private val parseCache = HashMap<String, ExtMove?>()

    private fun parse(label: String): ExtMove? {
        if (parseCache.containsKey(label)) return parseCache[label]
        val m = parseUncached(label)
        parseCache[label] = m
        return m
    }

    private fun parseUncached(raw: String): ExtMove? {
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
        if (i > 0) prefix = s.substring(0, i).toIntOrNull() ?: return null
        val rest = s.substring(i)
        if (rest.isEmpty() || rest.length > 2) return null
        val wide = rest.length == 2
        if (wide && rest[1] != 'w') return null
        val ax: Int
        val sg: Int
        var isSlice = false
        when (rest[0]) {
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
        val n = dim[ax]
        val from: Int
        val to: Int
        if (kind != Kind.BIG) {
            // 1x1x1 dan 2x2x1: hanya putaran sisi tunggal (tanpa wide, prefiks, atau slice tengah).
            if (wide || isSlice || prefix != 0) return null
            // 2x2x1: R/L/F/B wajib 180 derajat; U/D (sumbu Y, satu lapisan) boleh 90 atau 180 derajat.
            if (kind == Kind.DOMINO && ax != 1 && k != 2) return null
            from = 0
            to = 0
        } else if (isSlice) {
            if (n % 2 == 0 || wide || prefix != 0) return null
            from = (n - 1) / 2
            to = from
        } else if (wide) {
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
        return ExtMove(raw.trim(), ax, sg, from, to, k, wide)
    }

    private fun cmd(mv: ExtMove): MoveCommand =
        CoreBridge.move(mv.label, F3.axisVec(mv.axis, mv.sign), mv.wide)

    private fun cmdOf(label: String): MoveCommand = parse(label)?.let { cmd(it) } ?: CoreBridge.move(label)

    private fun coordOf(c: Cubie, axis: Int): Int = when (axis) { 0 -> c.ix; 1 -> c.iy; else -> c.iz }

    private fun inLayer(c: Cubie, mv: ExtMove): Boolean {
        val coord = coordOf(c, mv.axis)
        val depth = if (mv.sign > 0) dim[mv.axis] - 1 - coord else coord
        return depth >= mv.depthFrom && depth <= mv.depthTo
    }

    private fun slotPosition(c: Cubie): F3 = F3(centers[0][c.ix], centers[1][c.iy], centers[2][c.iz])

    private fun stepsOf(mv: ExtMove): Int = (((-mv.sign * mv.quarter) % 4) + 4) % 4

    /** Slot baru setelah rotasi [r]; null bila hasilnya bukan slot sah (mis. 90 derajat pada 2x2x1 sumbu X/Z). */
    private fun rotatedSlot(c: Cubie, r: IntArray): IntArray? {
        val dx = 2 * c.ix - (dim[0] - 1)
        val dy = 2 * c.iy - (dim[1] - 1)
        val dz = 2 * c.iz - (dim[2] - 1)
        val nx = r[0] * dx + r[1] * dy + r[2] * dz + (dim[0] - 1)
        val ny = r[3] * dx + r[4] * dy + r[5] * dz + (dim[1] - 1)
        val nz = r[6] * dx + r[7] * dy + r[8] * dz + (dim[2] - 1)
        if (nx % 2 != 0 || ny % 2 != 0 || nz % 2 != 0) return null
        val sx = nx / 2
        val sy = ny / 2
        val sz = nz / 2
        if (sx !in 0 until dim[0] || sy !in 0 until dim[1] || sz !in 0 until dim[2]) return null
        return intArrayOf(sx, sy, sz)
    }

    /** True bila kotak pembatas dunia keping (menurut orientasi [r]) persis sebesar sel slotnya. */
    private fun fitsSlot(r: IntArray, size: F3, ix: Int, iy: Int, iz: Int): Boolean {
        val idx = intArrayOf(ix, iy, iz)
        for (a in 0..2) {
            val ext = abs(r[a * 3]).toFloat() * size.x +
                abs(r[a * 3 + 1]).toFloat() * size.y +
                abs(r[a * 3 + 2]).toFloat() * size.z
            if (abs(ext - thick[a][idx[a]]) > 1e-3f) return false
        }
        return true
    }

    // ------------------------------ Kontrak PuzzleEngine ------------------------------

    override fun reset() {
        for (c in cubies) {
            c.ix = c.hx
            c.iy = c.hy
            c.iz = c.hz
            c.rot = EXT_ID3.copyOf()
        }
    }

    override fun getAvailableMoves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        when (kind) {
            Kind.SINGLE -> {
                for (f in "UDLRFB") {
                    out.add(cmdOf("$f"))
                    out.add(cmdOf("$f'"))
                    out.add(cmdOf("${f}2"))
                }
            }
            Kind.DOMINO -> {
                for (m in listOf("R2", "L2", "F2", "B2", "U", "U'", "U2", "D", "D'", "D2")) out.add(cmdOf(m))
            }
            Kind.BIG -> {
                for (f in "UDLRFB") {
                    out.add(cmdOf("$f"))
                    out.add(cmdOf("$f'"))
                    out.add(cmdOf("${f}2"))
                }
                for (m in listOf("M", "M'", "E", "E'", "S", "S'")) out.add(cmdOf(m))
                // Wide 2 lapisan dan 3 lapisan.
                for (w in intArrayOf(2, 3)) {
                    for (f in "RLUDFB") {
                        val base = if (w == 2) "${f}w" else "${w}${f}w"
                        out.add(cmdOf(base))
                        out.add(cmdOf("$base'"))
                        out.add(cmdOf("${base}2"))
                    }
                }
                // Slice dalam: lapisan ke-d dari tiap sisi (2R, 2L, 3R, 3L, ... sampai separuh dimensi).
                for (d in 2..(EXT_BIG_N / 2)) {
                    for (f in "RLUDFB") {
                        out.add(cmdOf("$d$f"))
                        out.add(cmdOf("$d$f'"))
                        out.add(cmdOf("$d${f}2"))
                    }
                }
            }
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
        val steps = stepsOf(mv)
        if (steps == 0) return
        val r = extAxisMatrix(mv.axis, steps)
        // Tahap 1: hitung semua slot baru; batalkan seluruh gerakan bila ada yang ilegal (nol posisi ilegal).
        val moved = ArrayList<Pair<Cubie, IntArray>>()
        for (c in cubies) {
            if (!inLayer(c, mv)) continue
            val ns = rotatedSlot(c, r) ?: return
            moved.add(Pair(c, ns))
        }
        for ((c, ns) in moved) {
            c.ix = ns[0]
            c.iy = ns[1]
            c.iz = ns[2]
            c.rot = extMatMul(r, c.rot)
        }
    }

    override fun buildRenderList(activeMove: MoveCommand?, animAngleRad: Float): List<CubieRenderData> {
        val mv = if (activeMove != null) parse(CoreBridge.labelOf(activeMove)) else null
        val q = if (mv != null) Q4.fromAxisAngle(F3.axisVec(mv.axis, mv.sign), animAngleRad) else null
        val out = ArrayList<CubieRenderData>(cubies.size)
        for (c in cubies) {
            var pos = slotPosition(c)
            var rot = Q4.fromMatrix(c.rot).normalized()
            var active = false
            if (mv != null && q != null && inLayer(c, mv)) {
                // Rigid-body: semua keping satu lapisan berputar pada pusat puzzle dengan sudut yang sama.
                pos = q.rotate(pos)
                rot = (q * rot).normalized()
                active = true
            }
            out.add(CoreBridge.render(c.id, c.meshKey, pos, rot, c.renderScale, c.colors, active))
        }
        return out
    }

    override fun checkSolved(): Boolean {
        if (kind == Kind.SINGLE) {
            return cubies[0].rot.contentEquals(EXT_ID3)
        }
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

    /** [depth] = kedalaman dari sisi positif sumbu [axis]; [kPos] = putaran searah sumbu positif (+1 / -1 / 2). */
    private fun labelFor(axis: Int, depth: Int, kPos: Int): String {
        val n = dim[axis]
        val fromNeg = n - 1 - depth
        if (depth == 0) return "${EXT_POS_LETTER[axis]}${suffixOf(kPos)}"
        if (fromNeg == 0) return "${EXT_NEG_LETTER[axis]}${suffixOf(-kPos)}"
        if (n % 2 == 1 && depth == (n - 1) / 2) {
            return when (axis) {
                0 -> "M${suffixOf(-kPos)}"
                1 -> "E${suffixOf(-kPos)}"
                else -> "S${suffixOf(kPos)}"
            }
        }
        return if (depth <= fromNeg) {
            "${depth + 1}${EXT_POS_LETTER[axis]}${suffixOf(kPos)}"
        } else {
            "${fromNeg + 1}${EXT_NEG_LETTER[axis]}${suffixOf(-kPos)}"
        }
    }

    override fun resolveSwipeMove(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): MoveCommand? {
        val c = cubies.getOrNull(cubieId) ?: return null
        val nrm = CoreBridge.toF3(faceNormal)
        val sw = CoreBridge.toF3(worldSwipeDir)
        if (nrm.length() < 1e-6f) return null

        val na = dominantAxis(nrm)
        val nSign = if (nrm.comp(na) >= 0f) 1 else -1
        val coord = coordOf(c, na)
        if (nSign > 0 && coord != dim[na] - 1) return null
        if (nSign < 0 && coord != 0) return null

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

        val dVec = F3.axisVec(bestAxis, bestSign)
        val r = nUnit.cross(dVec)
        val rAxis = dominantAxis(r)
        val rSign = if (r.comp(rAxis) > 0f) 1 else -1

        // 2x2x1: putaran terhadap sumbu X/Z hanya sah 180 derajat.
        val kPos = if (kind == Kind.DOMINO && rAxis != 1) 2 else -rSign
        val depthFromPos = dim[rAxis] - 1 - coordOf(c, rAxis)
        return cmdOf(labelFor(rAxis, depthFromPos, kPos))
    }

    // ------------------------------ Serialisasi ------------------------------

    override fun serializeState(): String {
        val sb = StringBuilder()
        sb.append("EXTCUBIC;").append(puzzleType.name).append(';').append(cubies.size)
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
            if (parts[0] != "EXTCUBIC" || parts[1] != puzzleType.name) return false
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
                if (x !in 0 until dim[0] || y !in 0 until dim[1] || z !in 0 until dim[2]) return false
                if (isHiddenInterior(x, y, z)) return false
                if (!seen.add((x * dim[1] + y) * dim[2] + z)) return false
                val m = IntArray(9) { f[4 + it].toInt() }
                if (!extIsRotation(m)) return false
                if (!fitsSlot(m, cubies[k].size, x, y, z)) return false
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
        when (kind) {
            Kind.SINGLE -> {
                for (axis in 0..2) for (k in intArrayOf(1, -1, 2)) out.add(cmdOf(labelFor(axis, 0, k)))
            }
            Kind.DOMINO -> {
                // U/D pada 2x2x1 hanya memutar seluruh puzzle (tidak mengubah susunan), jadi tidak ikut diacak.
                for (m in listOf("R2", "L2", "F2", "B2")) out.add(cmdOf(m))
            }
            Kind.BIG -> {
                for (axis in 0..2) for (depth in 0 until dim[axis]) for (k in intArrayOf(1, -1, 2)) {
                    out.add(cmdOf(labelFor(axis, depth, k)))
                }
            }
        }
        return out
    }

    override fun moveFromLabel(label: String): MoveCommand? {
        val mv = parse(label) ?: return null
        return cmd(mv)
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
