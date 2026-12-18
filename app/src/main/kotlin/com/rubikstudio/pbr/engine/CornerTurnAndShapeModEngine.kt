package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Engine puzzle shape-mod & corner-turning (Akun 5): IVY_CUBE, REDI_CUBE, FISHER_CUBE, GHOST_CUBE.
 *
 * Semua keping rigid-body pada grid 3x3 (pitch 1, setengah sisi 1.5). Mesh keping dibangun
 * ShapeModMeshHelper dengan origin = pusat sel grid asal keping, jadi orientasi awal = identitas.
 * Posisi di-snap ke slot terdekat dan quaternion di-snap ke grup rotasi kubus (24 elemen)
 * setelah tiap gerakan sehingga tidak ada drift numerik.
 *
 * Label gerakan: Ivy = UFR/DBR/UBL/DFL; Redi = 8 sudut (UFR, UFL, UBR, UBL, DFR, DFL, DBR, DBL);
 * Fisher & Ghost = R, L, U, D, F, B. Akhiran: (kosong) searah jarum jam dari luar, ' berlawanan, 2 putaran 180.
 */
class CornerTurnAndShapeModEngine(val type: PuzzleType) : PuzzleEngine, EngineExtras {

    override val puzzleType: PuzzleType
        get() = type

    private enum class Kind { IVY, REDI, FISHER, GHOST }

    private class Piece(
        val id: Int,
        val home: Vec3,
        val movable: Boolean,
        val customKey: String,
        val colors: List<FaceColor>,
        val symmetries: List<Quat>
    ) {
        var pos: Vec3 = home
        var rot: Quat = Quat.IDENTITY
    }

    private class MoveDef(
        val label: String,
        val index: Int,
        val axis: Vec3,
        val stepRad: Float,
        val minDot: Float,
        val allowHalf: Boolean
    )

    private class Parsed(val def: MoveDef, val k: Int)

    private companion object {
        const val FALLBACK_MESH_KEY = "CUBE_BEVEL"
        const val POS_TOL_SQ = 0.0025f
        const val RESTORE_TOL_SQ = 0.0225f
        const val SQRT3_F = 1.7320508f

        val ROT_GROUP: List<Quat> = buildRotationGroup()

        fun buildRotationGroup(): List<Quat> {
            val gens = listOf(
                Quat.fromAxisAngle(Vec3.UNIT_X, MathUtil.HALF_PI_F),
                Quat.fromAxisAngle(Vec3.UNIT_Y, MathUtil.HALF_PI_F)
            )
            val out = ArrayList<Quat>()
            out.add(Quat.IDENTITY)
            var i = 0
            while (i < out.size && out.size < 64) {
                for (g in gens) {
                    val c = (g * out[i]).normalized()
                    var dup = false
                    for (e in out) {
                        if (abs(e.dot(c)) > 0.999f) {
                            dup = true
                            break
                        }
                    }
                    if (!dup) out.add(c)
                }
                i++
            }
            return out
        }

        fun snapRot(q: Quat): Quat {
            val n = q.normalized()
            var best = Quat.IDENTITY
            var bestAbs = -1f
            var bestSigned = 1f
            for (g in ROT_GROUP) {
                val d = g.dot(n)
                val a = abs(d)
                if (a > bestAbs) {
                    bestAbs = a
                    best = g
                    bestSigned = d
                }
            }
            return if (bestSigned < 0f) Quat(-best.x, -best.y, -best.z, -best.w) else best
        }
    }

    private val kind: Kind = when (type) {
        PuzzleType.IVY_CUBE -> Kind.IVY
        PuzzleType.REDI_CUBE -> Kind.REDI
        PuzzleType.FISHER_CUBE -> Kind.FISHER
        PuzzleType.GHOST_CUBE -> Kind.GHOST
        else -> throw IllegalArgumentException("CornerTurnAndShapeModEngine tidak mendukung $type")
    }

    /** Fisher Cube: seluruh puzzle diputar 45 derajat pada sumbu Y di ruang dunia. */
    private val frame: Quat =
        if (kind == Kind.FISHER) Quat.fromAxisAngle(Vec3.UNIT_Y, MathUtil.PI_F / 4f) else Quat.IDENTITY

    private val pieces: List<Piece> = buildPieces()
    private val moves: List<MoveDef> = buildMoves()
    private val moveByLabel: Map<String, MoveDef> = moves.associateBy { it.label }
    private val slots: List<Vec3> = pieces.map { it.home }

    // ------------------------------ Konstruksi ------------------------------

    private fun familyName(): String = when (kind) {
        Kind.IVY -> "IVY"
        Kind.REDI -> "REDI"
        Kind.FISHER -> "FISHER"
        Kind.GHOST -> "GHOST"
    }

    private fun colorsFor(g: IntArray, parity: Int): List<FaceColor> {
        val allFaces = g[0] == 1 && g[1] == 1 && g[2] == 1
        val out = ArrayList<FaceColor>(6)
        for (a in 0..2) {
            val c = g[a] - 1
            for (side in 0..1) {
                val outer = allFaces || (side == 0 && c == 1) || (side == 1 && c == -1)
                val color = when {
                    !outer -> FaceColor.CORE_DARK
                    kind == Kind.GHOST -> if (parity % 2 == 0) FaceColor.SILVER else FaceColor.WHITE
                    else -> FaceColor.STANDARD_CUBE[a * 2 + side]
                }
                out.add(color)
            }
        }
        return out
    }

    private fun buildPieces(): List<Piece> {
        val out = ArrayList<Piece>()
        for (gx in 0..2) for (gy in 0..2) for (gz in 0..2) {
            val g = intArrayOf(gx, gy, gz)
            val c = intArrayOf(gx - 1, gy - 1, gz - 1)
            val nz = c.count { it != 0 }
            var include = false
            var movable = true
            when (kind) {
                Kind.IVY -> {
                    include = nz == 3 || nz == 1
                    movable = nz == 1 || (nz == 3 && c[0] * c[1] * c[2] > 0)
                }
                Kind.REDI -> {
                    include = nz == 3 || nz == 2 || nz == 0
                    movable = nz != 0
                }
                Kind.FISHER, Kind.GHOST -> {
                    include = nz >= 1
                    movable = true
                }
            }
            if (!include) continue
            val syms = ArrayList<Quat>()
            if (nz == 1) {
                val axis = Vec3(c[0].toFloat(), c[1].toFloat(), c[2].toFloat())
                if (kind == Kind.IVY) {
                    syms.add(Quat.fromAxisAngle(axis, MathUtil.PI_F))
                } else if (kind == Kind.FISHER) {
                    for (k in 1..3) syms.add(Quat.fromAxisAngle(axis, k * MathUtil.HALF_PI_F))
                }
            }
            val key = "SMOD_" + familyName() + "_" + gx + "_" + gy + "_" + gz
            out.add(
                Piece(
                    out.size,
                    Vec3(c[0].toFloat(), c[1].toFloat(), c[2].toFloat()),
                    movable,
                    key,
                    colorsFor(g, gx + gy + gz),
                    syms
                )
            )
        }
        return out
    }

    private fun buildMoves(): List<MoveDef> {
        val out = ArrayList<MoveDef>()
        val third = MathUtil.TWO_PI_F / 3f
        when (kind) {
            Kind.IVY -> {
                val names = arrayOf("UFR", "DBR", "UBL", "DFL")
                val signs = arrayOf(
                    intArrayOf(1, 1, 1), intArrayOf(1, -1, -1),
                    intArrayOf(-1, 1, -1), intArrayOf(-1, -1, 1)
                )
                for (i in names.indices) {
                    val s = signs[i]
                    val axis = Vec3(s[0].toFloat(), s[1].toFloat(), s[2].toFloat()).normalized()
                    out.add(MoveDef(names[i], out.size, axis, third, 0.4f, false))
                }
            }
            Kind.REDI -> {
                for (sy in intArrayOf(1, -1)) for (sz in intArrayOf(1, -1)) for (sx in intArrayOf(1, -1)) {
                    val label = (if (sy > 0) "U" else "D") + (if (sz > 0) "F" else "B") + (if (sx > 0) "R" else "L")
                    val axis = Vec3(sx.toFloat(), sy.toFloat(), sz.toFloat()).normalized()
                    out.add(MoveDef(label, out.size, axis, third, 0.9f, false))
                }
            }
            Kind.FISHER, Kind.GHOST -> {
                val names = arrayOf("R", "L", "U", "D", "F", "B")
                val axes = arrayOf(
                    Vec3.UNIT_X, Vec3(-1f, 0f, 0f), Vec3.UNIT_Y,
                    Vec3(0f, -1f, 0f), Vec3.UNIT_Z, Vec3(0f, 0f, -1f)
                )
                for (i in names.indices) {
                    out.add(MoveDef(names[i], out.size, axes[i], MathUtil.HALF_PI_F, 0.5f, true))
                }
            }
        }
        return out
    }

    // ------------------------------ Parsing & util ------------------------------

    private fun parse(label: String): Parsed? {
        val t = label.trim()
        if (t.isEmpty()) return null
        val k: Int
        val base: String
        when {
            t.endsWith("'") -> {
                k = -1
                base = t.dropLast(1)
            }
            t.endsWith("2") -> {
                k = 2
                base = t.dropLast(1)
            }
            else -> {
                k = 1
                base = t
            }
        }
        val def = moveByLabel[base] ?: return null
        if (k == 2 && !def.allowHalf) return null
        return Parsed(def, k)
    }

    private fun angleOf(def: MoveDef, k: Int): Float = -k.toFloat() * def.stepRad

    private fun cmd(def: MoveDef, k: Int): MoveCommand {
        val suffix = when (k) {
            -1 -> "'"
            2 -> "2"
            else -> ""
        }
        return MoveCommand(def.label + suffix, frame.rotate(def.axis), def.index, 0, angleOf(def, k), false)
    }

    private fun selects(def: MoveDef, p: Piece, pos: Vec3): Boolean =
        p.movable && pos.dot(def.axis) > def.minDot

    private fun nearestSlotIndex(p: Vec3): Int {
        var bi = 0
        var bd = Float.MAX_VALUE
        for (i in slots.indices) {
            val s = slots[i]
            val dx = p.x - s.x
            val dy = p.y - s.y
            val dz = p.z - s.z
            val d = dx * dx + dy * dy + dz * dz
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
            p.pos = p.home
            p.rot = Quat.IDENTITY
        }
    }

    override fun getAvailableMoves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        for (m in moves) {
            out.add(cmd(m, 1))
            out.add(cmd(m, -1))
            if (m.allowHalf) out.add(cmd(m, 2))
        }
        return out
    }

    override fun matchesSlice(cubieIndex: Int, move: MoveCommand): Boolean {
        val p = pieces.getOrNull(cubieIndex) ?: return false
        val pm = parse(move.label) ?: return false
        return selects(pm.def, p, p.pos)
    }

    override fun applyInstantMove(move: MoveCommand) {
        val pm = parse(move.label) ?: return
        val q = Quat.fromAxisAngle(pm.def.axis, angleOf(pm.def, pm.k))
        for (p in pieces) {
            if (selects(pm.def, p, p.pos)) {
                p.pos = slots[nearestSlotIndex(q.rotate(p.pos))]
                p.rot = snapRot(q * p.rot)
            }
        }
    }

    override fun buildRenderList(activeMove: MoveCommand?, animAngleRad: Float): List<CubieRenderData> {
        val pm = if (activeMove != null) parse(activeMove.label) else null
        val q = if (pm != null) Quat.fromAxisAngle(pm.def.axis, animAngleRad) else null
        val out = ArrayList<CubieRenderData>(pieces.size)
        for (p in pieces) {
            var pos = p.pos
            var rot = p.rot
            var active = false
            if (pm != null && q != null && selects(pm.def, p, p.pos)) {
                pos = q.rotate(pos)
                rot = (q * rot).normalized()
                active = true
            }
            val worldPos = frame.rotate(pos)
            val worldRot = (frame * rot).normalized()
            out.add(
                CubieRenderData(
                    p.id,
                    FALLBACK_MESH_KEY,
                    worldPos,
                    worldRot,
                    Vec3.ONE,
                    p.colors,
                    active,
                    customMeshKey = p.customKey
                )
            )
        }
        return out
    }

    /** Solved = setiap keping bergerak berada di slot asalnya dengan orientasi identitas (atau simetri meshnya). */
    override fun checkSolved(): Boolean {
        for (p in pieces) {
            if (!p.movable) continue
            val dx = p.pos.x - p.home.x
            val dy = p.pos.y - p.home.y
            val dz = p.pos.z - p.home.z
            if (dx * dx + dy * dy + dz * dz > POS_TOL_SQ) return false
            if (abs(p.rot.dot(Quat.IDENTITY)) > 0.999f) continue
            var ok = false
            for (s in p.symmetries) {
                if (abs(p.rot.dot(s)) > 0.999f) {
                    ok = true
                    break
                }
            }
            if (!ok) return false
        }
        return true
    }

    override fun resolveSwipeMove(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): MoveCommand? {
        val p = pieces.getOrNull(cubieId) ?: return null
        if (!p.movable) return null
        val inv = frame.conjugate()
        val nRaw = inv.rotate(faceNormal)
        if (nRaw.length() < 1e-6f) return null
        val n = nRaw.normalized()
        val swRaw = inv.rotate(worldSwipeDir)
        val swTan = swRaw - n * swRaw.dot(n)
        if (swTan.length() < 1e-5f) return null
        val s = swTan.normalized()

        val pos = p.pos
        val reach = 1.5f - pos.dot(n)
        val q = if (reach > 0f && reach < 1.2f) pos + n * reach else pos

        var best: MoveDef? = null
        var bestAbs = 0f
        var bestAl = 0f
        for (m in moves) {
            if (!selects(m, p, pos)) continue
            val v = m.axis.cross(q)
            val vt = v - n * v.dot(n)
            val len = vt.length()
            if (len < 1e-4f) continue
            val al = vt.dot(s) / len
            val a = abs(al)
            if (a > bestAbs + 1e-3f) {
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
        sb.append("SMOD;").append(type.name).append(';').append(pieces.size)
        for (p in pieces) {
            sb.append(';').append(p.id)
            sb.append(',').append(p.pos.x).append(',').append(p.pos.y).append(',').append(p.pos.z)
            sb.append(',').append(p.rot.x).append(',').append(p.rot.y)
            sb.append(',').append(p.rot.z).append(',').append(p.rot.w)
        }
        return sb.toString()
    }

    override fun restoreState(raw: String): Boolean {
        try {
            val parts = raw.trim().split(';')
            if (parts.size != pieces.size + 3) return false
            if (parts[0] != "SMOD" || parts[1] != type.name) return false
            if (parts[2].toInt() != pieces.size) return false
            val np = ArrayList<Vec3>(pieces.size)
            val nq = ArrayList<Quat>(pieces.size)
            val used = HashSet<Int>()
            for (k in pieces.indices) {
                val f = parts[k + 3].split(',')
                if (f.size != 8) return false
                if (f[0].toInt() != k) return false
                val v = FloatArray(7) { f[1 + it].toFloat() }
                for (x in v) if (x.isNaN() || x.isInfinite()) return false
                val pos = Vec3(v[0], v[1], v[2])
                val q = Quat(v[3], v[4], v[5], v[6])
                val qn = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
                if (abs(qn - 1f) > 0.01f) return false
                val si = nearestSlotIndex(pos)
                val s = slots[si]
                val dx = pos.x - s.x
                val dy = pos.y - s.y
                val dz = pos.z - s.z
                if (dx * dx + dy * dy + dz * dz > RESTORE_TOL_SQ) return false
                if (!used.add(si)) return false
                val sq = snapRot(q)
                if (abs(sq.dot(q.normalized())) < 0.98f) return false
                np.add(s)
                nq.add(sq)
            }
            for (k in pieces.indices) {
                pieces[k].pos = np[k]
                pieces[k].rot = nq[k]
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
        val pm = parse(move.label) ?: return move.angleRad
        return angleOf(pm.def, pm.k)
    }

    override fun turnsOf(move: MoveCommand): Int {
        val pm = parse(move.label) ?: return 1
        return abs(pm.k)
    }
}
