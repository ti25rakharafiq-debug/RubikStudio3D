package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import com.rubikstudio.pbr.render.MegaDodecaGeometry
import com.rubikstudio.pbr.render.MegaSeriesMeshHelper
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

// ======================================================================
// Backend internal (Square-1 / Gigaminx / Petaminx)
// ======================================================================

private interface MgBackend {
    fun reset()
    fun moves(): List<MoveCommand>
    fun matches(i: Int, m: MoveCommand): Boolean
    fun apply(m: MoveCommand)
    fun render(active: MoveCommand?, ang: Float): List<CubieRenderData>
    fun solved(): Boolean
    fun swipe(id: Int, n: Vec3, s: Vec3): MoveCommand?
    fun serialize(): String
    fun restore(raw: String): Boolean
    fun scramblePool(): List<MoveCommand>
    fun fromLabel(label: String): MoveCommand?
    fun totalAngle(m: MoveCommand): Float
    fun sliceAllowed(): Boolean
}

private fun mgRad(deg: Double): Float = Math.toRadians(deg).toFloat()

/** Kuaternion dari basis kolom (x, y, z) tangan-kanan (x cross y = z). */
private fun mgQuatFromBasis(x: Vec3, y: Vec3, z: Vec3): Quat {
    val m00 = x.x; val m10 = x.y; val m20 = x.z
    val m01 = y.x; val m11 = y.y; val m21 = y.z
    val m02 = z.x; val m12 = z.y; val m22 = z.z
    val tr = m00 + m11 + m22
    val q: Quat
    if (tr > 0f) {
        val s = 0.5f / sqrt(tr + 1f)
        q = Quat((m21 - m12) * s, (m02 - m20) * s, (m10 - m01) * s, 0.25f / s)
    } else if (m00 > m11 && m00 > m22) {
        val s = 2f * sqrt(1f + m00 - m11 - m22)
        q = Quat(0.25f * s, (m01 + m10) / s, (m02 + m20) / s, (m21 - m12) / s)
    } else if (m11 > m22) {
        val s = 2f * sqrt(1f + m11 - m00 - m22)
        q = Quat((m01 + m10) / s, 0.25f * s, (m12 + m21) / s, (m02 - m20) / s)
    } else {
        val s = 2f * sqrt(1f + m22 - m00 - m11)
        q = Quat((m02 + m20) / s, (m12 + m21) / s, 0.25f * s, (m10 - m01) / s)
    }
    return q.normalized()
}

// ======================================================================
// SQUARE-1
// ======================================================================

private class MgSq1Move(val type: Int, val layer: Int, val k: Int, val inv: Boolean)

private class MgPlan(val a: Int, val b: Int, val valid: Boolean, val inverse: Boolean)

/**
 * Square-1: tiap cincin (U/D) = 12 unit sudut 30 derajat. Per cincin 4 edge (1 unit) + 4 corner (2 unit).
 * Unit i mencakup sudut fisik [15 + 30i, 45 + 30i). Irisan "/" memotong di sudut 15 dan 195 derajat
 * sehingga hanya sah bila tidak ada keping yang melintasi batas unit 0 dan unit 6 pada kedua cincin.
 * Notasi: U(+k)/D(+k) = putar cincin k unit (k = 1..3 atau negatif), "/" = flip setengah kanan 180 derajat.
 * Move khusus "SCR" = makro acak yang SELALU sah (putar U, putar D, lalu "/") dipakai untuk scramble.
 */
private class MgSquareOne : MgBackend {

    private val unit: Float = (PI / 6.0).toFloat()
    private val flipAxis: Vec3 =
        Vec3(cos(Math.toRadians(105.0)).toFloat(), 0f, (-sin(Math.toRadians(105.0))).toFloat())
    private val sideCols: List<FaceColor> =
        listOf(FaceColor.RED, FaceColor.BLUE, FaceColor.ORANGE, FaceColor.GREEN)
    private val kind = IntArray(18) { id -> if (id >= 16) 2 else if (id % 8 < 4) 0 else 1 }
    private val colors: List<List<FaceColor>> = buildColors()
    private val initU = IntArray(12)
    private val initD = IntArray(12)
    private var ru = IntArray(12)
    private var rd = IntArray(12)
    private var eq = BooleanArray(2)
    private val macroLog = ArrayList<IntArray>()
    private var plan: MgPlan? = null

    init {
        for (k in 0..3) {
            val ce = 4 + k
            val ed = k
            initU[3 * k] = ce; initU[3 * k + 1] = ce; initU[3 * k + 2] = ed
            initD[3 * k] = ce + 8; initD[3 * k + 1] = ce + 8; initD[3 * k + 2] = ed + 8
        }
        reset()
    }

    private fun sideColor(mDeg: Int): FaceColor {
        val i = (((mDeg + 45) % 360) + 360) % 360 / 90
        return sideCols[i]
    }

    private fun buildColors(): List<List<FaceColor>> {
        val dark = FaceColor.CORE_DARK
        val out = ArrayList<List<FaceColor>>(18)
        for (id in 0 until 18) {
            if (id >= 16) {
                if (id == 16) out.add(listOf(dark, dark, sideColor(30), sideColor(90), sideColor(165)))
                else out.add(listOf(dark, dark, sideColor(210), sideColor(270), sideColor(345)))
            } else {
                val isD = id >= 8
                val k = id % 4
                val corner = (id % 8) >= 4
                val cap = if (isD) FaceColor.YELLOW else FaceColor.WHITE
                if (corner) {
                    val phi = 15 + 30 * (3 * k)
                    val a = if (isD) sideColor(phi + 45) else sideColor(phi + 15)
                    val b = if (isD) sideColor(phi + 15) else sideColor(phi + 45)
                    out.add(listOf(cap, dark, a, b, dark))
                } else {
                    val phi = 15 + 30 * (3 * k + 2)
                    out.add(listOf(cap, dark, sideColor(phi + 15), dark, dark))
                }
            }
        }
        return out
    }

    // ------------------------------ Logika status ------------------------------

    override fun reset() {
        ru = initU.copyOf()
        rd = initD.copyOf()
        eq = BooleanArray(2)
        macroLog.clear()
        plan = null
    }

    private fun rot(r: IntArray, k: Int): IntArray {
        val out = IntArray(12)
        for (i in 0 until 12) out[(((i + k) % 12) + 12) % 12] = r[i]
        return out
    }

    private fun allowed(u: IntArray, d: IntArray): Boolean =
        u[11] != u[0] && u[5] != u[6] && d[11] != d[0] && d[5] != d[6]

    override fun sliceAllowed(): Boolean = allowed(ru, rd)

    private fun flipArrays(u: IntArray, d: IntArray) {
        for (i in 0..5) {
            val t = u[i]
            u[i] = d[5 - i]
            d[5 - i] = t
        }
    }

    private fun doFlip() {
        flipArrays(ru, rd)
        eq[0] = !eq[0]
    }

    private fun validShifts(r: IntArray): List<Int> =
        (-5..6).filter { k ->
            val x = rot(r, k)
            x[11] != x[0] && x[5] != x[6]
        }

    private fun makePlan(inv: Boolean): MgPlan {
        if (!inv) {
            val ua = validShifts(ru)
            val db = validShifts(rd)
            if (ua.isEmpty() || db.isEmpty()) return MgPlan(0, 0, false, false)
            return MgPlan(ua[Random.nextInt(ua.size)], db[Random.nextInt(db.size)], true, false)
        }
        if (macroLog.isEmpty()) return MgPlan(0, 0, false, true)
        val l = macroLog[macroLog.size - 1]
        return MgPlan(l[0], l[1], true, true)
    }

    override fun solved(): Boolean =
        ru.contentEquals(initU) && rd.contentEquals(initD) && !eq[0] && !eq[1]

    // ------------------------------ Parsing & perintah ------------------------------

    private fun parse(label: String): MgSq1Move? {
        var t = label.trim().replace("(", "").replace(")", "").replace(" ", "")
        var inv = false
        if (t.endsWith("'")) {
            inv = true
            t = t.dropLast(1)
        }
        if (t == "/") return MgSq1Move(1, 0, 0, inv)
        if (t == "SCR") return MgSq1Move(2, 0, 0, inv)
        if (t.length < 2) return null
        val c = t[0].uppercaseChar()
        if (c != 'U' && c != 'D') return null
        val k0 = t.substring(1).replace("+", "").toIntOrNull() ?: return null
        val k = if (inv) -k0 else k0
        if (k == 0 || abs(k) > 11) return null
        return MgSq1Move(0, if (c == 'U') 0 else 1, k, false)
    }

    private fun cmdRing(layer: Int, k: Int): MoveCommand {
        val name = (if (layer == 0) "U" else "D") + "(" + (if (k > 0) "+" else "") + k + ")"
        return MoveCommand(name, Vec3.UNIT_Y, layer, 0, k * unit, false)
    }

    private fun cmdFlip(): MoveCommand = MoveCommand("/", flipAxis, 2, 0, PI.toFloat(), false)

    private fun cmdMacro(inv: Boolean): MoveCommand =
        MoveCommand(if (inv) "SCR'" else "SCR", Vec3.UNIT_Y, 3, 0, 1f, false)

    override fun fromLabel(label: String): MoveCommand? {
        val pm = parse(label) ?: return null
        return when (pm.type) {
            0 -> cmdRing(pm.layer, pm.k)
            1 -> cmdFlip()
            else -> cmdMacro(pm.inv)
        }
    }

    override fun moves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        for (layer in 0..1) {
            for (k in intArrayOf(1, 2, 3, -1, -2, -3)) out.add(cmdRing(layer, k))
        }
        out.add(cmdFlip())
        return out
    }

    override fun scramblePool(): List<MoveCommand> = listOf(cmdMacro(false))

    override fun totalAngle(m: MoveCommand): Float {
        val pm = parse(m.label) ?: return 0f
        return when (pm.type) {
            0 -> pm.k * unit
            1 -> if (allowed(ru, rd)) PI.toFloat() else 0f
            else -> {
                plan = makePlan(pm.inv)
                1f
            }
        }
    }

    private fun locate(id: Int): IntArray? {
        if (id >= 16) return intArrayOf(2, id - 16, 6)
        for (layer in 0..1) {
            val r = if (layer == 0) ru else rd
            for (i in 0 until 12) {
                if (r[i] == id && r[(i + 11) % 12] != id) {
                    return intArrayOf(layer, i, if (kind[id] == 1) 2 else 1)
                }
            }
        }
        return null
    }

    override fun matches(i: Int, m: MoveCommand): Boolean {
        val pm = parse(m.label) ?: return false
        val loc = locate(i) ?: return false
        return when (pm.type) {
            0 -> loc[0] == pm.layer
            1 -> if (loc[0] == 2) loc[1] == 0 else loc[1] in 0..5
            else -> false
        }
    }

    override fun apply(m: MoveCommand) {
        val pm = parse(m.label) ?: return
        when (pm.type) {
            0 -> if (pm.layer == 0) ru = rot(ru, pm.k) else rd = rot(rd, pm.k)
            1 -> if (allowed(ru, rd)) doFlip()
            else -> {
                val p = plan ?: makePlan(pm.inv)
                plan = null
                if (!p.valid) return
                if (!p.inverse) {
                    ru = rot(ru, p.a)
                    rd = rot(rd, p.b)
                    if (allowed(ru, rd)) doFlip()
                    macroLog.add(intArrayOf(p.a, p.b))
                } else {
                    if (allowed(ru, rd)) doFlip()
                    rd = rot(rd, -p.b)
                    ru = rot(ru, -p.a)
                    if (macroLog.isNotEmpty()) macroLog.removeAt(macroLog.size - 1)
                }
            }
        }
    }

    // ------------------------------ Render ------------------------------

    private fun keyOf(id: Int): String = when (kind[id]) {
        0 -> "MEGA_SQ1_EDGE"
        1 -> "MEGA_SQ1_CORNER"
        else -> "MEGA_SQ1_EQ"
    }

    private fun draw(
        u: IntArray, d: IntArray, e: BooleanArray,
        uAng: Float, dAng: Float, fAng: Float
    ): List<CubieRenderData> {
        val slots = arrayOfNulls<CubieRenderData>(18)
        val qU = if (uAng != 0f) Quat.fromAxisAngle(Vec3.UNIT_Y, uAng) else null
        val qD = if (dAng != 0f) Quat.fromAxisAngle(Vec3.UNIT_Y, dAng) else null
        val qF = if (fAng != 0f) Quat.fromAxisAngle(flipAxis, fAng) else null
        val scale = Vec3(1.5f, 1f, 1.5f)
        val flipQ = Quat.fromAxisAngle(Vec3.UNIT_X, PI.toFloat())
        for (layer in 0..1) {
            val ring = if (layer == 0) u else d
            val rq = if (layer == 0) qU else qD
            for (i in 0 until 12) {
                val p = ring[i]
                if (ring[(i + 11) % 12] == p) continue
                val w = if (kind[p] == 1) 2 else 1
                val startDeg = 15.0 + 30.0 * i
                var pos: Vec3
                var q: Quat
                if (layer == 0) {
                    pos = Vec3(0f, 1f, 0f)
                    q = Quat.fromAxisAngle(Vec3.UNIT_Y, mgRad(startDeg))
                } else {
                    pos = Vec3(0f, -1f, 0f)
                    q = Quat.fromAxisAngle(Vec3.UNIT_Y, mgRad(startDeg + 30.0 * w)) * flipQ
                }
                var active = false
                if (rq != null) {
                    pos = rq.rotate(pos)
                    q = rq * q
                    active = true
                }
                if (qF != null && i <= 5) {
                    pos = qF.rotate(pos)
                    q = qF * q
                    active = true
                }
                slots[p] = CubieRenderData(
                    id = p,
                    meshKey = "CUBE_BEVEL",
                    position = pos,
                    orientation = q.normalized(),
                    scale = scale,
                    faceColors = colors[p],
                    isActiveSlice = active,
                    customMeshKey = keyOf(p)
                )
            }
        }
        for (side in 0..1) {
            val id = 16 + side
            val start = 15.0 + 180.0 * side
            var pos = Vec3.ZERO
            var q = if (!e[side]) Quat.fromAxisAngle(Vec3.UNIT_Y, mgRad(start))
            else Quat.fromAxisAngle(Vec3.UNIT_Y, mgRad(start + 180.0)) * flipQ
            var active = false
            if (qF != null && side == 0) {
                pos = qF.rotate(pos)
                q = qF * q
                active = true
            }
            slots[id] = CubieRenderData(
                id = id,
                meshKey = "CUBE_BEVEL",
                position = pos,
                orientation = q.normalized(),
                scale = scale,
                faceColors = colors[id],
                isActiveSlice = active,
                customMeshKey = keyOf(id)
            )
        }
        return slots.filterNotNull()
    }

    override fun render(active: MoveCommand?, ang: Float): List<CubieRenderData> {
        val pm = if (active != null) parse(active.label) else null
        if (pm == null) return draw(ru, rd, eq, 0f, 0f, 0f)
        return when (pm.type) {
            0 -> if (pm.layer == 0) draw(ru, rd, eq, ang, 0f, 0f) else draw(ru, rd, eq, 0f, ang, 0f)
            1 -> draw(ru, rd, eq, 0f, 0f, ang)
            else -> {
                val p = plan ?: makePlan(pm.inv).also { plan = it }
                if (!p.valid) return draw(ru, rd, eq, 0f, 0f, 0f)
                val t = ang.coerceIn(0f, 1f)
                if (!p.inverse) {
                    if (t <= 0.5f) {
                        val t1 = t * 2f
                        draw(ru, rd, eq, p.a * unit * t1, p.b * unit * t1, 0f)
                    } else {
                        val t2 = (t - 0.5f) * 2f
                        draw(rot(ru, p.a), rot(rd, p.b), eq, 0f, 0f, PI.toFloat() * t2)
                    }
                } else {
                    if (t <= 0.5f) {
                        draw(ru, rd, eq, 0f, 0f, PI.toFloat() * t * 2f)
                    } else {
                        val u2 = ru.copyOf()
                        val d2 = rd.copyOf()
                        flipArrays(u2, d2)
                        val e2 = booleanArrayOf(!eq[0], eq[1])
                        val t2 = (t - 0.5f) * 2f
                        draw(u2, d2, e2, -p.a * unit * t2, -p.b * unit * t2, 0f)
                    }
                }
            }
        }
    }

    // ------------------------------ Swipe ------------------------------

    override fun swipe(id: Int, n: Vec3, s: Vec3): MoveCommand? {
        val loc = locate(id) ?: return null
        val nn = n.normalized()
        if (nn.length() < 1e-6f) return null
        val tang = s - nn * (s dot nn)
        if (tang.length() < 1e-5f) return null
        val t = tang.normalized()
        if (loc[0] == 2) return if (allowed(ru, rd)) cmdFlip() else null
        if (abs(t.y) > 0.6f) return if (allowed(ru, rd)) cmdFlip() else null
        val r: Vec3 = if (abs(nn.y) > 0.7f) {
            val midDeg = 15.0 + 30.0 * (loc[1] + loc[2] / 2.0)
            val a = Math.toRadians(midDeg)
            Vec3(cos(a).toFloat(), 0f, (-sin(a)).toFloat())
        } else {
            Vec3(nn.x, 0f, nn.z)
        }
        val dir = Vec3.UNIT_Y cross r
        val sign = if ((t dot dir) >= 0f) 1 else -1
        return cmdRing(loc[0], sign)
    }

    // ------------------------------ Serialisasi ------------------------------

    override fun serialize(): String {
        val sb = StringBuilder("SQ1;")
        sb.append(ru.joinToString(",")).append(';')
        sb.append(rd.joinToString(",")).append(';')
        sb.append(if (eq[0]) '1' else '0').append(if (eq[1]) '1' else '0').append(';')
        sb.append(macroLog.joinToString(",") { it[0].toString() + ":" + it[1] })
        return sb.toString()
    }

    private fun validRings(u: IntArray, d: IntArray): Boolean {
        val pos = Array(16) { ArrayList<Int>() }
        for (layer in 0..1) {
            val r = if (layer == 0) u else d
            for (i in 0 until 12) {
                if (r[i] !in 0..15) return false
                pos[r[i]].add(layer * 12 + i)
            }
        }
        for (id in 0 until 16) {
            if (kind[id] == 0) {
                if (pos[id].size != 1) return false
            } else {
                if (pos[id].size != 2) return false
                val a = pos[id][0]
                val b = pos[id][1]
                if (a / 12 != b / 12) return false
                val diff = ((a % 12) - (b % 12) + 12) % 12
                if (diff != 1 && diff != 11) return false
            }
        }
        return true
    }

    override fun restore(raw: String): Boolean {
        try {
            val p = raw.trim().split(';')
            if (p.size < 4 || p[0] != "SQ1") return false
            val u = p[1].split(',').map { it.toInt() }.toIntArray()
            val d = p[2].split(',').map { it.toInt() }.toIntArray()
            if (u.size != 12 || d.size != 12) return false
            if (p[3].length != 2) return false
            if (!validRings(u, d)) return false
            val log = ArrayList<IntArray>()
            if (p.size > 4 && p[4].isNotEmpty()) {
                for (e in p[4].split(',')) {
                    val ab = e.split(':')
                    if (ab.size != 2) return false
                    log.add(intArrayOf(ab[0].toInt(), ab[1].toInt()))
                }
            }
            ru = u
            rd = d
            eq = booleanArrayOf(p[3][0] == '1', p[3][1] == '1')
            macroLog.clear()
            macroLog.addAll(log)
            plan = null
            return true
        } catch (e: Exception) {
            return false
        }
    }
}

// ======================================================================
// GIGAMINX (5 lapis) & PETAMINX (9 lapis)
// ======================================================================

private class MgTile(
    val id: Int,
    val face: Int,
    val homePos: Vec3,
    val homeRot: Quat,
    val meshKey: String
) {
    var pos: Vec3 = homePos
    var rot: Quat = homeRot
}

private class MgMoveDef(val label: String, val axis: Vec3, val minDot: Float, val depth: Int)

private class MgPolyMove(val def: MgMoveDef, val k: Int)

/**
 * Dodecahedron reguler (jari-jari dalam 1) dengan bidang potong sejajar tiap muka pada kedalaman
 * [th] (dot(pos, normal) > th[j]). Permukaan dipartisi eksak oleh susunan bidang tersebut; tiap sel
 * di tiap muka menjadi satu ubin poligon (mesh dibagi per kelas simetri lewat kunci poligon).
 * Susunan bidang invarian terhadap grup ikosahedral sehingga setiap putaran 72 derajat memetakan
 * ubin ke ubin tanpa tumpang-tindih/z-fighting.
 */
private class MgDodeca(private val giga: Boolean) : MgBackend {

    private val series: String = if (giga) "GIGA" else "PETA"
    private val th: FloatArray =
        if (giga) floatArrayOf(0.6f, 0.2f) else floatArrayOf(0.778f, 0.556f, 0.333f, 0.111f)
    private val m: Int = th.size
    private val displayScale: Float = if (giga) 1.8f else 2.2f
    private val step: Float = (2.0 * PI / 5.0).toFloat()
    private val normals: Array<Vec3> = MegaDodecaGeometry.normals
    private val palette: List<FaceColor> = listOf(
        FaceColor.WHITE, FaceColor.GREEN, FaceColor.RED, FaceColor.PURPLE,
        FaceColor.CYAN, FaceColor.PINK, FaceColor.YELLOW, FaceColor.MAROON,
        FaceColor.SILVER, FaceColor.BLUE, FaceColor.ORANGE, FaceColor.LIME
    )
    private val tileColors: List<List<FaceColor>> = palette.map { listOf(it) }
    private val coreColors: List<FaceColor> = listOf(FaceColor.CORE_DARK)
    private val coreKey: String = "MEGA_" + series + "_CORE"
    private val defs: List<MgMoveDef> = buildDefs()
    private val byLabel: Map<String, MgMoveDef> = defs.associateBy { it.label }
    private val tiles: List<MgTile> = buildTiles()
    private val sx = FloatArray(tiles.size) { tiles[it].homePos.x }
    private val sy = FloatArray(tiles.size) { tiles[it].homePos.y }
    private val sz = FloatArray(tiles.size) { tiles[it].homePos.z }

    private fun buildDefs(): List<MgMoveDef> {
        val out = ArrayList<MgMoveDef>()
        for (f in 0 until 12) {
            for (j in 1..m) {
                val suf = when (j) {
                    1 -> ""
                    2 -> "w"
                    else -> j.toString() + "w"
                }
                out.add(MgMoveDef(MegaDodecaGeometry.faceNames[f] + suf, normals[f], th[j - 1], j))
            }
        }
        return out
    }

    // ------------------------------ Pembangkit ubin ------------------------------

    private fun area(poly: List<Vec3>): Float {
        var c = Vec3.ZERO
        for (i in 1 until poly.size - 1) c = c + ((poly[i] - poly[0]) cross (poly[i + 1] - poly[0]))
        return c.length() * 0.5f
    }

    private fun splitPoly(poly: List<Vec3>, n: Vec3, d: Float): List<List<Vec3>> {
        val eps = 1e-5f
        val sv = poly.map { (it dot n) - d }
        var anyPos = false
        var anyNeg = false
        for (v in sv) {
            if (v > eps) anyPos = true
            if (v < -eps) anyNeg = true
        }
        if (!(anyPos && anyNeg)) return listOf(poly)
        val a = ArrayList<Vec3>()
        val b = ArrayList<Vec3>()
        for (i in poly.indices) {
            val j = (i + 1) % poly.size
            val p = poly[i]
            val q = poly[j]
            val sp = sv[i]
            val sq = sv[j]
            if (sp > eps) a.add(p) else if (sp < -eps) b.add(p) else { a.add(p); b.add(p) }
            if ((sp > eps && sq < -eps) || (sp < -eps && sq > eps)) {
                val t = sp / (sp - sq)
                val x = p + (q - p) * t
                a.add(x)
                b.add(x)
            }
        }
        val out = ArrayList<List<Vec3>>(2)
        if (a.size >= 3 && area(a) > 2e-6f) out.add(a)
        if (b.size >= 3 && area(b) > 2e-6f) out.add(b)
        return out
    }

    private fun buildTiles(): List<MgTile> {
        val out = ArrayList<MgTile>()
        val keys = HashMap<String, String>()
        for (f in 0 until 12) {
            val n = normals[f]
            var polys: List<List<Vec3>> = listOf(MegaDodecaGeometry.faceVertices[f].toList())
            for (g in 0 until 12) {
                if (g == f) continue
                val ng = normals[g]
                for (d in th) {
                    val next = ArrayList<List<Vec3>>()
                    for (p in polys) next.addAll(splitPoly(p, ng, d))
                    polys = next
                }
            }
            for (poly in polys) {
                var ax = 0f
                var ay = 0f
                var az = 0f
                for (v in poly) { ax += v.x; ay += v.y; az += v.z }
                val o = Vec3(ax / poly.size, ay / poly.size, az / poly.size)
                val off = o - n
                val u = if (off.length() > 1e-4f) off.normalized()
                else (MegaDodecaGeometry.faceVertices[f][0] - n).normalized()
                val w = u cross n
                val lp = poly.map { v ->
                    val rel = v - o
                    floatArrayOf(rel dot u, rel dot w)
                }
                val sorted = lp.sortedBy { atan2(it[1].toDouble(), it[0].toDouble()) }
                val q = sorted.map { intArrayOf(Math.round(it[0] * 1000f), Math.round(it[1] * 1000f)) }
                var best = 0
                for (i in 1 until q.size) {
                    val c = q[i]
                    val b = q[best]
                    if (c[0] < b[0] || (c[0] == b[0] && c[1] < b[1])) best = i
                }
                val flat = IntArray(q.size * 2)
                for (i in q.indices) {
                    val src = q[(best + i) % q.size]
                    flat[2 * i] = src[0]
                    flat[2 * i + 1] = src[1]
                }
                val raw = MegaSeriesMeshHelper.polygonKey(series, flat)
                val key = keys.getOrPut(raw) { raw }
                out.add(MgTile(out.size, f, o, mgQuatFromBasis(u, n, w), key))
            }
        }
        return out
    }

    // ------------------------------ Util ------------------------------

    private fun parse(label: String): MgPolyMove? {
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
        val def = byLabel[base] ?: return null
        return MgPolyMove(def, k)
    }

    private fun cmd(def: MgMoveDef, k: Int): MoveCommand =
        MoveCommand(
            def.label + (if (k < 0) "'" else ""),
            def.axis, def.depth, def.depth - 1,
            -k.toFloat() * step, def.depth >= 2
        )

    private fun nearestSlot(p: Vec3): Int {
        var bi = 0
        var bd = Float.MAX_VALUE
        for (i in sx.indices) {
            val dx = p.x - sx[i]
            val dy = p.y - sy[i]
            val dz = p.z - sz[i]
            val d = dx * dx + dy * dy + dz * dz
            if (d < bd) {
                bd = d
                bi = i
            }
        }
        return bi
    }

    private fun nearestFace(v: Vec3): Int {
        var bi = 0
        var bd = -Float.MAX_VALUE
        for (i in normals.indices) {
            val d = v dot normals[i]
            if (d > bd) {
                bd = d
                bi = i
            }
        }
        return bi
    }

    // ------------------------------ Kontrak ------------------------------

    override fun reset() {
        for (t in tiles) {
            t.pos = t.homePos
            t.rot = t.homeRot
        }
    }

    override fun sliceAllowed(): Boolean = true

    override fun moves(): List<MoveCommand> {
        val out = ArrayList<MoveCommand>()
        for (d in defs) {
            out.add(cmd(d, 1))
            out.add(cmd(d, -1))
        }
        return out
    }

    override fun scramblePool(): List<MoveCommand> = moves()

    override fun fromLabel(label: String): MoveCommand? {
        val pm = parse(label) ?: return null
        return cmd(pm.def, pm.k)
    }

    override fun totalAngle(m: MoveCommand): Float {
        val pm = parse(m.label) ?: return 0f
        return -pm.k.toFloat() * step
    }

    override fun matches(i: Int, m: MoveCommand): Boolean {
        val t = tiles.getOrNull(i) ?: return false
        val pm = parse(m.label) ?: return false
        return (t.pos dot pm.def.axis) > pm.def.minDot
    }

    override fun apply(m: MoveCommand) {
        val pm = parse(m.label) ?: return
        val q = Quat.fromAxisAngle(pm.def.axis, -pm.k.toFloat() * step)
        for (t in tiles) {
            if ((t.pos dot pm.def.axis) > pm.def.minDot) {
                t.pos = tiles[nearestSlot(q.rotate(t.pos))].homePos
                t.rot = (q * t.rot).normalized()
            }
        }
    }

    override fun render(active: MoveCommand?, ang: Float): List<CubieRenderData> {
        val pm = if (active != null) parse(active.label) else null
        val q = if (pm != null) Quat.fromAxisAngle(pm.def.axis, ang) else null
        val s = displayScale
        val sc = Vec3(s, s, s)
        val out = ArrayList<CubieRenderData>(tiles.size + 1)
        for (t in tiles) {
            var pos = t.pos
            var rot = t.rot
            var act = false
            if (pm != null && q != null && (t.pos dot pm.def.axis) > pm.def.minDot) {
                pos = q.rotate(pos)
                rot = (q * rot).normalized()
                act = true
            }
            out.add(
                CubieRenderData(
                    id = t.id,
                    meshKey = "DODECA_PIECE",
                    position = pos * s,
                    orientation = rot,
                    scale = sc,
                    faceColors = tileColors[t.face],
                    isActiveSlice = act,
                    customMeshKey = t.meshKey
                )
            )
        }
        out.add(
            CubieRenderData(
                id = tiles.size,
                meshKey = "DODECA_PIECE",
                position = Vec3.ZERO,
                orientation = Quat.IDENTITY,
                scale = sc,
                faceColors = coreColors,
                isActiveSlice = false,
                customMeshKey = coreKey
            )
        )
        return out
    }

    override fun solved(): Boolean {
        val fc = IntArray(12) { -1 }
        for (t in tiles) {
            val wf = nearestFace(t.rot.rotate(Vec3.UNIT_Y))
            if (fc[wf] == -1) fc[wf] = t.face
            else if (fc[wf] != t.face) return false
        }
        return true
    }

    override fun swipe(id: Int, n: Vec3, s: Vec3): MoveCommand? {
        val t = tiles.getOrNull(id) ?: return null
        val nn = n.normalized()
        if (nn.length() < 1e-6f) return null
        val tang = s - nn * (s dot nn)
        if (tang.length() < 1e-5f) return null
        val sw = tang.normalized()
        val pos = t.pos
        var best: MgMoveDef? = null
        var bestAbs = 0f
        var bestAl = 0f
        for (f in 0 until 12) {
            val axis = normals[f]
            var lvl = 0
            if ((axis dot nn) > 0.99f) {
                lvl = 1
            } else {
                val d = pos dot axis
                for (j in 0 until m) if (d > th[j]) lvl = j + 1
            }
            if (lvl == 0) continue
            val def = defs[f * m + (lvl - 1)]
            val v = def.axis cross pos
            val vt = v - nn * (v dot nn)
            val len = vt.length()
            if (len < 1e-4f) continue
            val al = (vt dot sw) / len
            val a = abs(al)
            if (a > bestAbs + 1e-3f) {
                best = def
                bestAbs = a
                bestAl = al
            }
        }
        if (best == null || bestAbs < 0.22f) return null
        return cmd(best, if (bestAl > 0f) -1 else 1)
    }

    override fun serialize(): String {
        val sb = StringBuilder()
        sb.append("MEGA;").append(series).append(';').append(tiles.size)
        for (t in tiles) {
            sb.append(';').append(t.id)
            sb.append(',').append(t.pos.x).append(',').append(t.pos.y).append(',').append(t.pos.z)
            sb.append(',').append(t.rot.x).append(',').append(t.rot.y)
            sb.append(',').append(t.rot.z).append(',').append(t.rot.w)
        }
        return sb.toString()
    }

    override fun restore(raw: String): Boolean {
        try {
            val parts = raw.trim().split(';')
            if (parts.size != tiles.size + 3) return false
            if (parts[0] != "MEGA" || parts[1] != series) return false
            if (parts[2].toInt() != tiles.size) return false
            val np = ArrayList<Vec3>(tiles.size)
            val nq = ArrayList<Quat>(tiles.size)
            val used = HashSet<Int>()
            for (k in tiles.indices) {
                val f = parts[k + 3].split(',')
                if (f.size != 8) return false
                if (f[0].toInt() != k) return false
                val v = FloatArray(7) { f[1 + it].toFloat() }
                for (x in v) if (x.isNaN() || x.isInfinite()) return false
                val pos = Vec3(v[0], v[1], v[2])
                val q = Quat(v[3], v[4], v[5], v[6])
                val qn = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
                if (abs(qn - 1f) > 0.01f) return false
                val si = nearestSlot(pos)
                if (pos.distanceTo(tiles[si].homePos) > 0.15f) return false
                if (!used.add(si)) return false
                np.add(tiles[si].homePos)
                nq.add(q.normalized())
            }
            for (k in tiles.indices) {
                tiles[k].pos = np[k]
                tiles[k].rot = nq[k]
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }
}

// ======================================================================
// ENGINE PUBLIK
// ======================================================================

/**
 * Engine untuk SQUARE_1, GIGAMINX, PETAMINX.
 * Customs mesh: customMeshKey = "MEGA_..." (diisi dengan named argument) + meshKey fallback bentuk lama.
 */
class SquareOneAndGigaPetaEngine(val type: PuzzleType) : PuzzleEngine, EngineExtras {

    override val puzzleType: PuzzleType = type

    private val impl: MgBackend = when (type) {
        PuzzleType.SQUARE_1 -> MgSquareOne()
        PuzzleType.GIGAMINX -> MgDodeca(true)
        PuzzleType.PETAMINX -> MgDodeca(false)
        else -> throw IllegalArgumentException("SquareOneAndGigaPetaEngine tidak mendukung $type")
    }

    /** Square-1: true bila irisan "/" tidak membelah keping 60 derajat mana pun (selalu true untuk mega-minx). */
    fun isSliceAllowed(): Boolean = impl.sliceAllowed()

    override fun reset() = impl.reset()

    override fun getAvailableMoves(): List<MoveCommand> = impl.moves()

    override fun matchesSlice(cubieIndex: Int, move: MoveCommand): Boolean = impl.matches(cubieIndex, move)

    override fun applyInstantMove(move: MoveCommand) = impl.apply(move)

    override fun buildRenderList(activeMove: MoveCommand?, animAngleRad: Float): List<CubieRenderData> =
        impl.render(activeMove, animAngleRad)

    override fun checkSolved(): Boolean = impl.solved()

    override fun resolveSwipeMove(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): MoveCommand? =
        impl.swipe(cubieId, faceNormal, worldSwipeDir)

    override fun serializeState(): String = impl.serialize()

    override fun restoreState(raw: String): Boolean = impl.restore(raw)

    // ------------------------------ EngineExtras ------------------------------

    override fun scrambleMoves(): List<MoveCommand> = impl.scramblePool()

    override fun moveFromLabel(label: String): MoveCommand? = impl.fromLabel(label)

    override fun totalAngleRad(move: MoveCommand): Float = impl.totalAngle(move)

    override fun turnsOf(move: MoveCommand): Int = 1
}
