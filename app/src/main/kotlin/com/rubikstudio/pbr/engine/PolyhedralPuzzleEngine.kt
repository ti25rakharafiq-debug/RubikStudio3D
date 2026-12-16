package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * ===================== ENGINE POLIHEDRAL (AKUN 2, V2) =====================
 * Pyraminx, Mastermorphix, Skewb, Megaminx. Semua gerakan = rotasi seluruh piece yang
 * dot(posisi, sumbu) > ambang, sebesar -k * (2*pi/n) terhadap sumbu keluar (k=+1 searah jarum jam
 * dari luar, k=-1 untuk "'"). Posisi di-snap ke slot terdekat (rotasi simetri => slot memetakan slot).
 *
 * Output render:
 *   position   = currentPos * displayScale
 *   orientation= currentRot (rotasi dunia lengkap, sudah memuat homeRot)
 *   scale      = (displayScale * kindSize * fill) seragam. kindSize membedakan jenis piece pada meshKey yang sama
 *                (Pyraminx: tip 0.6 / axial 0.95 / edge 0.8; Skewb: center 0.8 / corner 0.9;
 *                 Mastermorphix: corner 0.9 / edge 0.8 / center 0.7; Megaminx: center 0.85 / edge 0.9 / corner 1.0).
 *                fill (0.96..0.97) menyisakan celah tipis antar-piece agar tidak berebut piksel (z-fighting).
 *   faceColors = FaceColor persis per stiker; jumlah elemen = jumlah stiker piece (1, 2, atau 3).
 *   homeRot    = rotasi terpendek yang memetakan +Y ke arah homePos (piece di titik asal: identitas).
 *   Urutan stiker: urutan indeks sisi menaik (sisi tetrahedron i = sisi di seberang sumbu i, normal -u_i;
 *   Skewb: 0:+X 1:-X 2:+Y 3:-Y 4:+Z 5:-Z).
 * Nama gerakan:
 *   Pyraminx: U L R B (dua lapisan atas) dan u l r b (hanya tip). Mastermorphix & Skewb: U L R B.
 *   Megaminx: U F R BR BL L D DFR DRB DB DBL DLF.
 *
 * Audit geometri (satuan "unit" sebelum dikali displayScale):
 *   Pyraminx / Mastermorphix: sumbu = 4 puncak tetrahedron (panjang 1). Bidang sisi pada jarak 1/3 dari pusat.
 *     Bidang potong Pyraminx pada 1/9 (lapisan atas ke-2) dan 5/9 (tip); piece: tip 2/3, axial 0.40, edge 0.577.
 *     Mastermorphix: potongan dalam melewati pusat; corner 0.75, edge 0.577, center 1/3.
 *   Skewb: kubus +-1, sumbu diagonal ruang (empat), potongan melewati pusat => 4 corner + 3 center berputar.
 *   Megaminx: dodecahedron berjari-jari dalam 1 (center 1, edge 1.176, corner 1.258); sisi memutar 11 piece.
 * Radius pembatas hasil (pusat piece terjauh x displayScale): Pyraminx 1.27, Mastermorphix 1.43,
 *   Skewb 2.60, Megaminx 1.57 (ditambah setengah ukuran piece).
 * =====================================================================
 */

private class PieceDef(
    val homePos: F3,
    val stickerFaces: IntArray,
    val stickerNormals: Array<F3>,
    val sizeFactor: Float
)

private class MoveDef(val label: String, val axis: F3, val minDot: Float)

private class Spec(
    val meshKey: String,
    val stepRad: Float,
    val displayScale: Float,
    /** Jarak bidang sisi dari pusat (unit), dipakai memperkirakan titik sentuh stiker saat swipe. */
    val faceDist: Float,
    /** Pengali ukuran piece untuk celah antar-piece. */
    val fill: Float,
    val faceNormals: Array<F3>,
    val palette: IntArray,
    val pieces: List<PieceDef>,
    val moves: List<MoveDef>
)

private class PolyMove(val def: MoveDef, val k: Int)

private class Piece(val id: Int, val def: PieceDef, palette: IntArray) {
    val homePos: F3 = def.homePos
    val homeRot: Q4 =
        if (homePos.length() < 1e-5f) Q4.IDENTITY else Q4.fromTo(F3.Y, homePos.normalized())
    var currentPos: F3 = homePos
    var currentRot: Q4 = homeRot
    val localNormals: Array<F3> = Array(def.stickerNormals.size) {
        homeRot.conjugate().rotate(def.stickerNormals[it])
    }
    val faceColors: IntArray = IntArray(def.stickerFaces.size) { palette[def.stickerFaces[it]] }
}

// ------------------------------ Pembangun spesifikasi ------------------------------

private fun tetraAxes(): Array<F3> {
    val k = 1f / sqrt(3f)
    return arrayOf(F3(k, k, k), F3(k, -k, -k), F3(-k, k, -k), F3(-k, -k, k))
}

private fun buildPyraminx(): Spec {
    val u = tetraAxes()
    val faceN = Array(4) { -u[it] }
    val pieces = ArrayList<PieceDef>()
    // 4 tips
    for (i in 0..3) {
        val faces = (0..3).filter { it != i }.toIntArray()
        pieces.add(PieceDef(u[i] * (2f / 3f), faces, Array(faces.size) { faceN[faces[it]] }, 0.6f))
    }
    // 4 axial centers
    for (i in 0..3) {
        val faces = (0..3).filter { it != i }.toIntArray()
        pieces.add(PieceDef(u[i] * 0.40f, faces, Array(faces.size) { faceN[faces[it]] }, 0.95f))
    }
    // 6 edges
    for (i in 0..3) for (j in i + 1..3) {
        val faces = (0..3).filter { it != i && it != j }.toIntArray()
        pieces.add(PieceDef((u[i] + u[j]) * 0.5f, faces, Array(faces.size) { faceN[faces[it]] }, 0.8f))
    }
    val names = arrayOf("U", "L", "R", "B")
    val moves = ArrayList<MoveDef>()
    for (i in 0..3) {
        // Bidang potong lapisan ke-2 pada 1/9: tip(.667) axial(.40) 3 edge(.333) di atas; sisanya <= -0.133.
        moves.add(MoveDef(names[i], u[i], 0.10f))
        // Bidang potong tip pada 5/9: hanya tip (.667) di atas; axial (.40) di bawah.
        moves.add(MoveDef(names[i].lowercase(), u[i], 0.53f))
    }
    val palette = intArrayOf(
        FaceColor.GREEN.argb, FaceColor.RED.argb, FaceColor.BLUE.argb, FaceColor.YELLOW.argb
    )
    return Spec("TETRA_PIECE", (2.0 * PI / 3.0).toFloat(), 1.9f, 1f / 3f, 0.96f, faceN, palette, pieces, moves)
}

private fun buildMastermorphix(): Spec {
    val u = tetraAxes()
    val faceN = Array(4) { -u[it] }
    val pieces = ArrayList<PieceDef>()
    // 4 corner
    for (i in 0..3) {
        val faces = (0..3).filter { it != i }.toIntArray()
        pieces.add(PieceDef(u[i] * 0.75f, faces, Array(faces.size) { faceN[faces[it]] }, 0.9f))
    }
    // 6 edge
    for (i in 0..3) for (j in i + 1..3) {
        val faces = (0..3).filter { it != i && it != j }.toIntArray()
        pieces.add(PieceDef((u[i] + u[j]) * 0.5f, faces, Array(faces.size) { faceN[faces[it]] }, 0.8f))
    }
    // 4 deep-cut face center
    for (k in 0..3) {
        pieces.add(PieceDef(faceN[k] * (1f / 3f), intArrayOf(k), arrayOf(faceN[k]), 0.7f))
    }
    val names = arrayOf("U", "L", "R", "B")
    val moves = ArrayList<MoveDef>()
    // Potongan dalam melewati pusat: 7 piece (1 corner, 3 edge, 3 center) berputar; sisanya 7 diam.
    for (i in 0..3) moves.add(MoveDef(names[i], u[i], 0.0f))
    val palette = intArrayOf(
        FaceColor.PINK.argb, FaceColor.CYAN.argb, FaceColor.PURPLE.argb, FaceColor.LIME.argb
    )
    return Spec("MORPHIX_PIECE", (2.0 * PI / 3.0).toFloat(), 1.9f, 1f / 3f, 0.96f, faceN, palette, pieces, moves)
}

private fun buildSkewb(): Spec {
    val faceN = arrayOf(
        F3(1f, 0f, 0f), F3(-1f, 0f, 0f), F3(0f, 1f, 0f),
        F3(0f, -1f, 0f), F3(0f, 0f, 1f), F3(0f, 0f, -1f)
    )
    val pieces = ArrayList<PieceDef>()
    for (f in 0..5) pieces.add(PieceDef(faceN[f], intArrayOf(f), arrayOf(faceN[f]), 0.8f))
    for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) for (sz in intArrayOf(-1, 1)) {
        val faces = intArrayOf(if (sx > 0) 0 else 1, if (sy > 0) 2 else 3, if (sz > 0) 4 else 5)
        pieces.add(
            PieceDef(
                F3(sx.toFloat(), sy.toFloat(), sz.toFloat()), faces,
                Array(3) { faceN[faces[it]] }, 0.9f
            )
        )
    }
    val k = 1f / sqrt(3f)
    // Bidang potong melewati pusat (dot = 0): 4 corner + 3 center di sisi positif berputar.
    val moves = listOf(
        MoveDef("U", F3(k, k, k), 0.0f),
        MoveDef("L", F3(-k, -k, k), 0.0f),
        MoveDef("R", F3(k, -k, -k), 0.0f),
        MoveDef("B", F3(-k, k, -k), 0.0f)
    )
    return Spec("SKEWB_PIECE", (2.0 * PI / 3.0).toFloat(), 1.5f, 1f, 0.97f, faceN, Palette.CUBE, pieces, moves)
}

private fun buildMegaminx(): Spec {
    val s = 2f / sqrt(5f)
    val c = 1f / sqrt(5f)
    val names = arrayOf("U", "F", "R", "BR", "BL", "L", "D", "DFR", "DRB", "DB", "DBL", "DLF")
    val normals = Array(12) { F3.ZERO }
    normals[0] = F3(0f, 1f, 0f)
    for (j in 0 until 5) {
        val th = (72.0 * j) * PI / 180.0
        normals[1 + j] = F3(s * sin(th).toFloat(), c, s * cos(th).toFloat())
    }
    normals[6] = F3(0f, -1f, 0f)
    for (j in 0 until 5) {
        val th = (36.0 + 72.0 * j) * PI / 180.0
        normals[7 + j] = F3(s * sin(th).toFloat(), -c, s * cos(th).toFloat())
    }
    fun adj(a: Int, b: Int): Boolean = abs(normals[a].dot(normals[b]) - c) < 0.05f

    val pieces = ArrayList<PieceDef>()
    // 12 center (jarak bidang sisi = 1)
    for (f in 0 until 12) pieces.add(PieceDef(normals[f], intArrayOf(f), arrayOf(normals[f]), 0.85f))
    // 30 edge: titik tengah rusuk pada dua bidang sisi bertetangga (jarak 1.176)
    for (a in 0 until 12) for (b in a + 1 until 12) {
        if (!adj(a, b)) continue
        val pos = (normals[a] + normals[b]) * (1f / (1f + c))
        pieces.add(PieceDef(pos, intArrayOf(a, b), arrayOf(normals[a], normals[b]), 0.9f))
    }
    // 20 corner: tiga sisi yang saling bertetangga (jarak 1.258)
    for (a in 0 until 12) for (b in a + 1 until 12) for (d in b + 1 until 12) {
        if (!adj(a, b) || !adj(a, d) || !adj(b, d)) continue
        val pos = (normals[a] + normals[b] + normals[d]) * (1f / (1f + 2f * c))
        pieces.add(PieceDef(pos, intArrayOf(a, b, d), arrayOf(normals[a], normals[b], normals[d]), 1.0f))
    }
    // Putaran sisi: center+5 edge+5 corner (dot = 1.0). Piece terdekat berikutnya hanya dot <= 0.236.
    val moves = ArrayList<MoveDef>()
    for (f in 0 until 12) moves.add(MoveDef(names[f], normals[f], 0.62f))
    // Pasangan sisi berseberangan memakai pasangan warna: U/D, F/DB, R/DBL, BR/DLF, BL/DFR, L/DRB.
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
    return Spec("DODECA_PIECE", (2.0 * PI / 5.0).toFloat(), 1.25f, 1f, 0.97f, normals, palette, pieces, moves)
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

    private val pieces: List<Piece> = spec.pieces.mapIndexed { i, d -> Piece(i, d, spec.palette) }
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

    /** MoveCommand dengan sumbu putar fisik yang akurat. */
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
                p.currentRot = (q * p.currentRot).normalized()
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
            out.add(CoreBridge.render(p.id, spec.meshKey, pos * s, rot, F3(sc, sc, sc), p.faceColors, active))
        }
        return out
    }

    private fun nearestFace(v: F3): Int {
        var bi = 0
        var bd = -Float.MAX_VALUE
        for (i in spec.faceNormals.indices) {
            val d = v.dot(spec.faceNormals[i])
            if (d > bd) {
                bd = d
                bi = i
            }
        }
        return bi
    }

    override fun checkSolved(): Boolean {
        val faceColor = IntArray(spec.faceNormals.size) { -1 }
        for (p in pieces) {
            for (i in p.def.stickerFaces.indices) {
                val wn = p.currentRot.rotate(p.localNormals[i])
                val wf = nearestFace(wn)
                val col = p.def.stickerFaces[i]
                if (faceColor[wf] == -1) faceColor[wf] = col
                else if (faceColor[wf] != col) return false
            }
        }
        return true
    }

    /**
     * Swipe -> gerakan. Titik sentuh diperkirakan sebagai proyeksi pusat piece ke bidang sisi yang disentuh,
     * q = p + n * (faceDist - p.n). Untuk tiap gerakan kandidat (piece berada di himpunan putarnya) kecepatan
     * titik sentuh saat rotasi positif (tangan kanan) = axis x q. Gerakan yang arah kecepatannya (pada bidang
     * sisi) paling sejajar dengan swipe dipilih; searah => rotasi positif => "'", berlawanan => putaran dasar.
     * Pada beberapa gerakan sesumbu (mis. u dan U) dipilih lapisan tersempit yang memuat piece.
     */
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
        if (best == null || bestAbs < 0.30f) return null
        // Rotasi positif (tangan kanan) menggerakkan titik searah swipe bila al > 0 => itu putaran berlawanan jarum jam => "'".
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
                np.add(slots[si])
                nq.add(q.normalized())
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
