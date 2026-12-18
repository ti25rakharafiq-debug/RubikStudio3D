package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Keping kanonik per meshKey: persis keping yang dipakai BevelMeshBuilder untuk membangun mesh
 * (posisi rumah + daftar normal stiker dunia dalam URUTAN slot mesh).
 */
private class Canon(val meshKey: String, val home: F3, val normals: Array<F3>)

private class PieceDef(
    val homePos: F3,
    val canon: Canon,
    val sizeFactor: Float = 1.0f
)

private class MoveDef(val label: String, val axis: F3, val minDot: Float)

private class Spec(
    val stepRad: Float,
    val displayScale: Float,
    val faceDist: Float,
    val fill: Float,
    val faceNormals: Array<F3>,
    val palette: IntArray,
    val pieces: List<PieceDef>,
    val moves: List<MoveDef>,
    val symGens: List<Q4>
)

private class PolyMove(val def: MoveDef, val k: Int)

private fun qDot(a: Q4, b: Q4): Float = a.x * b.x + a.y * b.y + a.z * b.z + a.w * b.w

/** Penutup grup rotasi dari generator (dedup q ~ -q). */
private fun buildGroup(gens: List<Q4>): List<Q4> {
    val out = ArrayList<Q4>()
    out.add(Q4.IDENTITY)
    var i = 0
    while (i < out.size && out.size < 200) {
        val e = out[i]
        i++
        for (g in gens) {
            val c = (g * e).normalized()
            var dup = false
            for (x in out) {
                if (abs(qDot(x, c)) > 0.999f) {
                    dup = true
                    break
                }
            }
            if (!dup) out.add(c)
        }
    }
    return out
}

/** Rotasi yang memetakan +Y ke [dir] (arah satuan), identik dengan bingkai lokal mesh di BevelMeshBuilder. */
private fun meshFrameInv(dir: F3): Q4 {
    if (dir.y > 0.999999f) return Q4.IDENTITY
    if (dir.y < -0.999999f) return Q4.fromAxisAngle(F3(0f, 0f, 1f), PI.toFloat())
    return Q4.fromTo(F3.Y, dir)
}

private fun nearestFaceIndex(v: F3, faceNormals: Array<F3>): Int {
    var bi = 0
    var bd = -Float.MAX_VALUE
    for (i in faceNormals.indices) {
        val d = v.dot(faceNormals[i])
        if (d > bd) {
            bd = d
            bi = i
        }
    }
    return bi
}

private class Piece(val id: Int, val def: PieceDef, spec: Spec, group: List<Q4>) {
    val homePos: F3 = def.homePos
    val homeRot: Q4
    val stickerFaces: IntArray
    val localNormals: Array<F3>
    val faceColors: IntArray

    var currentPos: F3 = homePos
    var currentRot: Q4

    init {
        val canon = def.canon
        // Simetri g (anggota grup) yang memetakan keping kanonik ke keping ini.
        var best = Q4.IDENTITY
        var bd = Float.MAX_VALUE
        for (g in group) {
            val d = g.rotate(canon.home).distSq(homePos)
            if (d < bd) {
                bd = d
                best = g
            }
        }
        val frameC = meshFrameInv(canon.home.normalized())
        homeRot = (best * frameC).normalized()
        // Normal stiker dunia = g * normal kanonik (urutan = slot mesh); warna dari normal muka terbesar (dot).
        val wn = Array(canon.normals.size) { best.rotate(canon.normals[it]).normalized() }
        stickerFaces = IntArray(wn.size) { nearestFaceIndex(wn[it], spec.faceNormals) }
        val inv = homeRot.conjugate()
        localNormals = Array(wn.size) { inv.rotate(wn[it]) }
        faceColors = IntArray(wn.size) { spec.palette[stickerFaces[it]] }
        currentRot = homeRot
    }
}

private fun tetraAxes(): Array<F3> {
    val k = 1f / sqrt(3f)
    return arrayOf(F3(k, k, k), F3(k, -k, -k), F3(-k, k, -k), F3(-k, -k, k))
}

private fun tetraGens(u: Array<F3>): List<Q4> {
    val step = (2.0 * PI / 3.0).toFloat()
    return List(4) { Q4.fromAxisAngle(u[it], step) }
}

private fun buildPyraminx(): Spec {
    val u = tetraAxes()
    // Normal muka keluar: muka i berada di seberang vertex i (dot(normal, pusat muka) = 1/3 > 0).
    val faceN = Array(4) { -u[it] }
    val triple = arrayOf(faceN[1], faceN[2], faceN[3])
    val cTip = Canon("PYRA_TIP", u[0] * (2f / 3f), triple)
    val cAxial = Canon("PYRA_AXIAL", u[0] * 0.40f, triple)
    val cEdge = Canon("PYRA_EDGE", (u[0] + u[1]) * 0.5f, arrayOf(faceN[2], faceN[3]))

    val pieces = ArrayList<PieceDef>()
    for (i in 0..3) pieces.add(PieceDef(u[i] * (2f / 3f), cTip))
    for (i in 0..3) pieces.add(PieceDef(u[i] * 0.40f, cAxial))
    for (i in 0..3) for (j in i + 1..3) pieces.add(PieceDef((u[i] + u[j]) * 0.5f, cEdge))

    val names = arrayOf("U", "L", "R", "B")
    val moves = ArrayList<MoveDef>()
    for (i in 0..3) {
        moves.add(MoveDef(names[i], u[i], 0.10f))
        moves.add(MoveDef(names[i].lowercase(), u[i], 0.53f))
    }
    val palette = intArrayOf(
        FaceColor.GREEN.argb, FaceColor.RED.argb, FaceColor.BLUE.argb, FaceColor.YELLOW.argb
    )
    return Spec(
        (2.0 * PI / 3.0).toFloat(), 2.0f, 1f / 3f, 0.965f,
        faceN, palette, pieces, moves, tetraGens(u)
    )
}

private fun buildMastermorphix(): Spec {
    val u = tetraAxes()
    val faceN = Array(4) { -u[it] }
    val triple = arrayOf(faceN[1], faceN[2], faceN[3])
    val cCorner = Canon("MORPHIX_CORNER", u[0] * 0.75f, triple)
    val cEdge = Canon("MORPHIX_EDGE", (u[0] + u[1]) * 0.5f, arrayOf(faceN[2], faceN[3]))
    val cCenter = Canon("MORPHIX_CENTER", faceN[0] * (1f / 3f), arrayOf(faceN[0]))

    val pieces = ArrayList<PieceDef>()
    for (i in 0..3) pieces.add(PieceDef(u[i] * 0.75f, cCorner))
    for (i in 0..3) for (j in i + 1..3) pieces.add(PieceDef((u[i] + u[j]) * 0.5f, cEdge))
    for (k in 0..3) pieces.add(PieceDef(faceN[k] * (1f / 3f), cCenter))

    val names = arrayOf("U", "L", "R", "B")
    val moves = ArrayList<MoveDef>()
    for (i in 0..3) moves.add(MoveDef(names[i], u[i], 0.05f))
    val palette = intArrayOf(
        FaceColor.PINK.argb, FaceColor.CYAN.argb, FaceColor.PURPLE.argb, FaceColor.LIME.argb
    )
    return Spec(
        (2.0 * PI / 3.0).toFloat(), 2.0f, 1f / 3f, 0.965f,
        faceN, palette, pieces, moves, tetraGens(u)
    )
}

private fun buildSkewb(): Spec {
    val faceN = arrayOf(
        F3(1f, 0f, 0f), F3(-1f, 0f, 0f), F3(0f, 1f, 0f),
        F3(0f, -1f, 0f), F3(0f, 0f, 1f), F3(0f, 0f, -1f)
    )
    val cCenter = Canon("SKEWB_CENTER", F3(0f, 1f, 0f), arrayOf(F3(0f, 1f, 0f)))
    val cCorner = Canon(
        "SKEWB_CORNER", F3(1f, 1f, 1f),
        arrayOf(F3(1f, 0f, 0f), F3(0f, 1f, 0f), F3(0f, 0f, 1f))
    )
    val pieces = ArrayList<PieceDef>()
    for (f in 0..5) pieces.add(PieceDef(faceN[f], cCenter))
    for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
        pieces.add(PieceDef(F3(sx.toFloat(), sy.toFloat(), sz.toFloat()), cCorner))
    }
    val k = 1f / sqrt(3f)
    val moves = listOf(
        MoveDef("U", F3(k, k, k), 0.05f),
        MoveDef("L", F3(-k, -k, k), 0.05f),
        MoveDef("R", F3(k, -k, -k), 0.05f),
        MoveDef("B", F3(-k, k, -k), 0.05f)
    )
    // Grup simetri kubus penuh (24) agar kedua tetrahedron sudut terpetakan ke bingkai mesh kanonik.
    val q90 = (PI / 2.0).toFloat()
    val gens = listOf(
        Q4.fromAxisAngle(F3(1f, 0f, 0f), q90),
        Q4.fromAxisAngle(F3(0f, 1f, 0f), q90),
        Q4.fromAxisAngle(F3(0f, 0f, 1f), q90)
    )
    return Spec((2.0 * PI / 3.0).toFloat(), 1.5f, 1f, 0.97f, faceN, Palette.CUBE, pieces, moves, gens)
}

private fun buildMegaminx(): Spec {
    // Rasio emas eksak; cos(sudut antar-normal muka bertetangga) = 1/sqrt(5) = 1/(2*phi-1).
    val phi = (1f + sqrt(5f)) / 2f
    val c = 1f / (2f * phi - 1f)
    val s = sqrt(1f - c * c)
    val names = arrayOf("U", "F", "R", "BR", "BL", "L", "D", "DFR", "DRB", "DB", "DBL", "DLF")
    val normals = Array(12) { F3.ZERO }
    normals[0] = F3(0f, 1f, 0f)
    for (j in 0 until 5) {
        val th = (72.0 * j) * PI / 180.0
        normals[1 + j] = F3(s * sin(th).toFloat(), c, s * cos(th).toFloat()).normalized()
    }
    normals[6] = F3(0f, -1f, 0f)
    for (j in 0 until 5) {
        val th = (36.0 + 72.0 * j) * PI / 180.0
        normals[7 + j] = F3(s * sin(th).toFloat(), -c, s * cos(th).toFloat()).normalized()
    }
    fun adj(a: Int, b: Int): Boolean = abs(normals[a].dot(normals[b]) - c) < 0.05f

    val cCenter = Canon("DODECA_CENTER", normals[0], arrayOf(normals[0]))
    val cEdge = Canon(
        "DODECA_EDGE", (normals[0] + normals[1]) * (1f / (1f + c)),
        arrayOf(normals[0], normals[1])
    )
    val cCorner = Canon(
        "DODECA_CORNER", (normals[0] + normals[1] + normals[2]) * (1f / (1f + 2f * c)),
        arrayOf(normals[0], normals[1], normals[2])
    )

    val pieces = ArrayList<PieceDef>()
    for (f in 0 until 12) pieces.add(PieceDef(normals[f], cCenter))
    for (a in 0 until 12) for (b in a + 1 until 12) {
        if (!adj(a, b)) continue
        pieces.add(PieceDef((normals[a] + normals[b]) * (1f / (1f + c)), cEdge))
    }
    for (a in 0 until 12) for (b in a + 1 until 12) for (d in b + 1 until 12) {
        if (!adj(a, b) || !adj(a, d) || !adj(b, d)) continue
        pieces.add(PieceDef((normals[a] + normals[b] + normals[d]) * (1f / (1f + 2f * c)), cCorner))
    }
    // Lapisan muka: dot = 1.0; lapisan berikutnya paling tinggi 0.618 -> ambang 0.8 aman.
    val moves = ArrayList<MoveDef>()
    for (f in 0 until 12) moves.add(MoveDef(names[f], normals[f], 0.8f))
    val palette = intArrayOf(
        FaceColor.WHITE.argb,   // 0  U
        FaceColor.GREEN.argb,   // 1  F
        FaceColor.RED.argb,     // 2  R
        FaceColor.PURPLE.argb,  // 3  BR
        FaceColor.CYAN.argb,    // 4  BL
        FaceColor.PINK.argb,    // 5  L
        FaceColor.YELLOW.argb,  // 6  D
        FaceColor.MAROON.argb,  // 7  DFR
        FaceColor.SILVER.argb,  // 8  DRB
        FaceColor.BLUE.argb,    // 9  DB
        FaceColor.ORANGE.argb,  // 10 DBL
        FaceColor.LIME.argb     // 11 DLF
    )
    val step = (2.0 * PI / 5.0).toFloat()
    val gens = List(12) { Q4.fromAxisAngle(normals[it], step) }
    return Spec(step, 1.35f, 1f, 0.968f, normals, palette, pieces, moves, gens)
}

// ================================= ENGINE POLIHEDRAL =================================

class PolyhedralPuzzleEngine(override val puzzleType: PuzzleType) : PuzzleEngine, EngineExtras {

    private val spec: Spec = when (puzzleType) {
        PuzzleType.PYRAMINX -> buildPyraminx()
        PuzzleType.MASTERMORPHIX -> buildMastermorphix()
        PuzzleType.SKEWB -> buildSkewb()
        PuzzleType.MEGAMINX -> buildMegaminx()
        else -> throw IllegalArgumentException("PolyhedralPuzzleEngine tidak mendukung $puzzleType")
    }

    private val group: List<Q4> = buildGroup(spec.symGens)
    private val pieces: List<Piece> = spec.pieces.mapIndexed { i, d -> Piece(i, d, spec, group) }
    private val slots: List<F3> = pieces.map { it.homePos }
    private val moveByLabel: Map<String, MoveDef> = spec.moves.associateBy { it.label }
    private val parseCache = HashMap<String, PolyMove?>()

    private fun parse(label: String): PolyMove? {
        if (parseCache.containsKey(label)) return parseCache[label]
        val t = label.trim()
        val k: Int
        val base: String
        if (t.endsWith("'")) {
            k = -1
            base = t.dropLast(1)
        } else {
            k = 1
            base = t
        }
        val def = moveByLabel[base]
        val m = if (def == null) null else PolyMove(def, k)
        parseCache[label] = m
        return m
    }

    private fun cmd(def: MoveDef, k: Int): MoveCommand =
        CoreBridge.move(if (k < 0) def.label + "'" else def.label, def.axis, false)

    private fun snap(p: F3): F3 = slots[nearestSlotIndex(p)]

    private fun nearestSlotIndex(p: F3): Int {
        var bi = 0
        var bd = Float.MAX_VALUE
        for (i in slots.indices) {
            val d = p.distSq(slots[i])
            if (d < bd) {
                bd = d
                bi = i
            }
        }
        return bi
    }

    /** Snap orientasi ke elemen grup simetri terdekat (anti-drift); null bila terlalu jauh dari grup. */
    private fun snapRot(p: Piece, q: Q4): Q4? {
        val r = (q * p.homeRot.conjugate()).normalized()
        var best = group[0]
        var bd = -1f
        for (g in group) {
            val d = abs(qDot(g, r))
            if (d > bd) {
                bd = d
                best = g
            }
        }
        if (bd < 0.98f) return null
        return (best * p.homeRot).normalized()
    }

    // ------------------------------ Kontrak PuzzleEngine ------------------------------

    override fun reset() {
        for (p in pieces) {
            p.currentPos = p.homePos
            p.currentRot = p.homeRot
        }
    }

    override fun getAvailableMoves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        for (m in spec.moves) {
            out.add(cmd(m, 1))
            out.add(cmd(m, -1))
        }
        return out
    }

    override fun matchesSlice(cubieIndex: Int, move: MoveCommand): Boolean {
        val p = pieces.getOrNull(cubieIndex) ?: return false
        val pm = parse(CoreBridge.labelOf(move)) ?: return false
        return p.currentPos.dot(pm.def.axis) > pm.def.minDot
    }

    override fun applyInstantMove(move: MoveCommand) {
        val pm = parse(CoreBridge.labelOf(move)) ?: return
        val q = Q4.fromAxisAngle(pm.def.axis, -pm.k.toFloat() * spec.stepRad)
        for (p in pieces) {
            if (p.currentPos.dot(pm.def.axis) > pm.def.minDot) {
                p.currentPos = snap(q.rotate(p.currentPos))
                val raw = (q * p.currentRot).normalized()
                p.currentRot = snapRot(p, raw) ?: raw
            }
        }
    }

    override fun buildRenderList(activeMove: MoveCommand?, animAngleRad: Float): List<CubieRenderData> {
        val pm = if (activeMove != null) parse(CoreBridge.labelOf(activeMove)) else null
        val q = if (pm != null) Q4.fromAxisAngle(pm.def.axis, animAngleRad) else null
        val s = spec.displayScale
        val out = ArrayList<CubieRenderData>(pieces.size)
        for (p in pieces) {
            var pos = p.currentPos
            var rot = p.currentRot
            var active = false
            if (pm != null && q != null && p.currentPos.dot(pm.def.axis) > pm.def.minDot) {
                pos = q.rotate(pos)
                rot = (q * rot).normalized()
                active = true
            }
            val sc = s * p.def.sizeFactor * spec.fill
            out.add(CoreBridge.render(p.id, p.def.canon.meshKey, pos * s, rot, F3(sc, sc, sc), p.faceColors, active))
        }
        return out
    }

    override fun checkSolved(): Boolean {
        val faceColor = IntArray(spec.faceNormals.size) { -1 }
        for (p in pieces) {
            for (i in p.stickerFaces.indices) {
                val wn = p.currentRot.rotate(p.localNormals[i])
                val wf = nearestFaceIndex(wn, spec.faceNormals)
                if (wn.dot(spec.faceNormals[wf]) < 0.9f) return false
                val col = p.stickerFaces[i]
                if (faceColor[wf] == -1) faceColor[wf] = col
                else if (faceColor[wf] != col) return false
            }
        }
        // Setiap muka harus punya warna unik.
        val seen = HashSet<Int>()
        for (c in faceColor) {
            if (c == -1) continue
            if (!seen.add(c)) return false
        }
        return true
    }

    /** Daftar masalah geometri (kosong = valid). Berguna untuk uji cepat. */
    fun validateGeometry(): List<String> {
        val out = ArrayList<String>()
        for (i in spec.faceNormals.indices) {
            if (abs(spec.faceNormals[i].length() - 1f) > 1e-3f) out.add("normal muka $i tidak satuan")
        }
        for (p in pieces) {
            for (i in p.stickerFaces.indices) {
                val wn = p.currentRot.rotate(p.localNormals[i])
                if (p.currentPos.dot(wn) <= 0f) out.add("stiker keping ${p.id} menghadap ke dalam")
                if (wn.dot(spec.faceNormals[p.stickerFaces[i]]) < 0.99f) out.add("stiker keping ${p.id} tidak sejajar muka")
            }
        }
        return out
    }

    override fun resolveSwipeMove(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): MoveCommand? {
        val p = pieces.getOrNull(cubieId) ?: return null
        val n = CoreBridge.toF3(faceNormal)
        if (n.length() < 1e-6f) return null
        val nn = n.normalized()
        val swRaw = CoreBridge.toF3(worldSwipeDir)
        val swTan = swRaw - nn * swRaw.dot(nn)
        if (swTan.length() < 1e-5f) return null
        val s = swTan.normalized()

        val pos = p.currentPos
        val q = pos + nn * (spec.faceDist - pos.dot(nn))

        var best: MoveDef? = null
        var bestAbs = 0f
        var bestAl = 0f
        for (m in spec.moves) {
            if (pos.dot(m.axis) <= m.minDot) continue
            val v = m.axis.cross(q)
            val vt = v - nn * v.dot(nn)
            val len = vt.length()
            if (len < 1e-4f) continue
            val al = vt.dot(s) / len
            val a = abs(al)
            val better = a > bestAbs + 1e-3f ||
                (abs(a - bestAbs) <= 1e-3f && best != null && m.minDot > best.minDot)
            if (better) {
                best = m
                bestAbs = a
                bestAl = al
            }
        }
        if (best == null || bestAbs < 0.22f) return null
        return cmd(best, if (bestAl > 0f) -1 else 1)
    }

    // ------------------------------ Serialisasi ------------------------------

    override fun serializeState(): String {
        val sb = StringBuilder()
        sb.append("POLY;").append(puzzleType.name).append(';').append(pieces.size)
        for (p in pieces) {
            sb.append(';').append(p.id)
            sb.append(',').append(p.currentPos.x).append(',').append(p.currentPos.y).append(',').append(p.currentPos.z)
            sb.append(',').append(p.currentRot.x).append(',').append(p.currentRot.y)
            sb.append(',').append(p.currentRot.z).append(',').append(p.currentRot.w)
        }
        return sb.toString()
    }

    override fun restoreState(raw: String): Boolean {
        try {
            val parts = raw.trim().split(';')
            if (parts.size != pieces.size + 3) return false
            if (parts[0] != "POLY" || parts[1] != puzzleType.name) return false
            if (parts[2].toInt() != pieces.size) return false
            val np = ArrayList<F3>(pieces.size)
            val nq = ArrayList<Q4>(pieces.size)
            val used = HashSet<Int>()
            for (k in pieces.indices) {
                val f = parts[k + 3].split(',')
                if (f.size != 8) return false
                if (f[0].toInt() != k) return false
                val v = FloatArray(7) { f[1 + it].toFloat() }
                for (x in v) if (x.isNaN() || x.isInfinite()) return false
                val pos = F3(v[0], v[1], v[2])
                val q = Q4(v[3], v[4], v[5], v[6])
                val qn = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
                if (abs(qn - 1f) > 0.01f) return false
                val si = nearestSlotIndex(pos)
                if (pos.distSq(slots[si]) > 0.02f) return false
                if (!used.add(si)) return false
                val snapped = snapRot(pieces[k], q.normalized()) ?: return false
                np.add(slots[si])
                nq.add(snapped)
            }
            for (k in pieces.indices) {
                pieces[k].currentPos = np[k]
                pieces[k].currentRot = nq[k]
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    // ------------------------------ EngineExtras ------------------------------

    override fun scrambleMoves(): List<MoveCommand> = getAvailableMoves()

    override fun moveFromLabel(label: String): MoveCommand? {
        val pm = parse(label) ?: return null
        return cmd(pm.def, pm.k)
    }

    override fun totalAngleRad(move: MoveCommand): Float {
        val pm = parse(CoreBridge.labelOf(move)) ?: return 0f
        return -pm.k.toFloat() * spec.stepRad
    }

    override fun turnsOf(move: MoveCommand): Int = 1
}
