package com.rubikstudio.pbr.render

import com.rubikstudio.pbr.core.Vec3
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Geometri dodecahedron reguler (jari-jari dalam = 1). Dipakai bersama oleh
 * MegaSeriesMeshHelper (mesh inti) dan SquareOneAndGigaPetaEngine (potongan permukaan).
 */
object MegaDodecaGeometry {
    private val C: Float = (1.0 / sqrt(5.0)).toFloat()

    val faceNames: Array<String> =
        arrayOf("U", "F", "R", "BR", "BL", "L", "D", "DFR", "DRB", "DB", "DBL", "DLF")

    val normals: Array<Vec3> = createNormals()

    /** 5 titik sudut tiap muka (3D, terurut mengelilingi normal muka). */
    val faceVertices: Array<Array<Vec3>> = createFaceVertices()

    fun adjacent(a: Int, b: Int): Boolean = abs((normals[a] dot normals[b]) - C) < 0.05f

    private fun createNormals(): Array<Vec3> {
        val s = (2.0 / sqrt(5.0)).toFloat()
        val out = ArrayList<Vec3>(12)
        out.add(Vec3(0f, 1f, 0f))
        for (j in 0 until 5) {
            val th = Math.toRadians(72.0 * j)
            out.add(Vec3((s * sin(th)).toFloat(), C, (s * cos(th)).toFloat()))
        }
        out.add(Vec3(0f, -1f, 0f))
        for (j in 0 until 5) {
            val th = Math.toRadians(36.0 + 72.0 * j)
            out.add(Vec3((s * sin(th)).toFloat(), -C, (s * cos(th)).toFloat()))
        }
        return out.toTypedArray()
    }

    private fun createFaceVertices(): Array<Array<Vec3>> {
        return Array(12) { f ->
            val n = normals[f]
            val vs = ArrayList<Vec3>()
            for (g in 0 until 12) {
                if (g == f || !adjacent(f, g)) continue
                for (h in g + 1 until 12) {
                    if (h == f || !adjacent(f, h) || !adjacent(g, h)) continue
                    vs.add((n + normals[g] + normals[h]) * (1f / (1f + 2f * C)))
                }
            }
            val ref = if (abs(n.y) < 0.9f) Vec3.UNIT_Y else Vec3.UNIT_X
            val t1 = (n cross ref).normalized()
            val t2 = n cross t1
            vs.sortedBy { v ->
                val rel = v - n
                atan2((rel dot t2).toDouble(), (rel dot t1).toDouble())
            }.toTypedArray()
        }
    }
}

/** Akumulator mesh datar sederhana (stride 10 float, sama dengan BevelMeshBuilder). */
private class MegaAcc {
    private val s = BevelMeshBuilder.STRIDE_FLOATS
    private var vd = FloatArray(s * 64)
    private var vc = 0
    private var idx = IntArray(192)
    private var ic = 0

    private fun vert(
        px: Float, py: Float, pz: Float,
        nx: Float, ny: Float, nz: Float,
        u: Float, v: Float, slot: Float, ao: Float
    ): Int {
        val need = (vc + 1) * s
        if (need > vd.size) vd = vd.copyOf(max(need, vd.size * 2))
        val o = vc * s
        vd[o] = px; vd[o + 1] = py; vd[o + 2] = pz
        vd[o + 3] = nx; vd[o + 4] = ny; vd[o + 5] = nz
        vd[o + 6] = u; vd[o + 7] = v
        vd[o + 8] = slot; vd[o + 9] = ao
        return vc++
    }

    private fun push(a: Int, b: Int, c: Int) {
        if (ic + 3 > idx.size) idx = idx.copyOf(idx.size * 2)
        idx[ic++] = a; idx[ic++] = b; idx[ic++] = c
    }

    private fun tri(a: Int, b: Int, c: Int, n: FloatArray) {
        val ao = a * s; val bo = b * s; val co = c * s
        val e1x = vd[bo] - vd[ao]; val e1y = vd[bo + 1] - vd[ao + 1]; val e1z = vd[bo + 2] - vd[ao + 2]
        val e2x = vd[co] - vd[ao]; val e2y = vd[co + 1] - vd[ao + 1]; val e2z = vd[co + 2] - vd[ao + 2]
        val cx = e1y * e2z - e1z * e2y
        val cy = e1z * e2x - e1x * e2z
        val cz = e1x * e2y - e1y * e2x
        if (cx * n[0] + cy * n[1] + cz * n[2] < 0f) push(a, c, b) else push(a, b, c)
    }

    /** Poligon konveks datar (kipas segitiga) dengan normal [n]; UV planar dari x,z. */
    fun flat(pts: List<FloatArray>, n: FloatArray, slot: Float, ao: Float, us: Float) {
        if (pts.size < 3) return
        val base = vc
        for (p in pts) vert(p[0], p[1], p[2], n[0], n[1], n[2], p[0] * us + 0.5f, p[2] * us + 0.5f, slot, ao)
        for (i in 1 until pts.size - 1) tri(base, base + i, base + i + 1, n)
    }

    fun finish(): MeshData {
        val v = vd.copyOf(vc * s)
        val ind = idx.copyOf(ic)
        val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (k in 0 until vc) {
            for (a in 0 until 3) {
                val x = v[k * s + a]
                if (x < mn[a]) mn[a] = x
                if (x > mx[a]) mx[a] = x
            }
        }
        if (vc == 0) {
            for (a in 0 until 3) { mn[a] = 0f; mx[a] = 0f }
        }
        return MeshData(v, ind, mn, mx, false)
    }
}

/**
 * Mesh ringan seri MEGA_ (Square-1, Gigaminx, Petaminx). Semua hasil di-cache (thread-safe)
 * sehingga keping simetris memakai satu mesh/VBO yang sama.
 *
 * Kunci yang dikenali (selain prefix "MEGA_" -> null):
 *  - MEGA_SQ1_CORNER / MEGA_SQ1_EDGE / MEGA_SQ1_EQ : prisma kite 60 derajat, baji 30 derajat, blok equator.
 *  - MEGA_GIGA_P<n>_x1_z1_... / MEGA_PETA_P<n>_...  : ubin poligon (koordinat x1000, bingkai lokal ubin).
 *  - MEGA_GIGA_CORE / MEGA_PETA_CORE                : inti dodecahedron gelap.
 *  - Kunci MEGA_ lain                                : ubin pentagon generik ringan.
 */
object MegaSeriesMeshHelper {

    private val cache = ConcurrentHashMap<String, MeshData>()

    private val RB: Float = (1.0 / cos(Math.toRadians(15.0))).toFloat()
    private val RT: Float = sqrt(2f)

    /** Membuat kunci ubin poligon dari koordinat terkuantisasi [q] = x1,z1,x2,z2,... (satuan 0.001). */
    fun polygonKey(series: String, q: IntArray): String {
        val n = q.size / 2
        val sb = StringBuilder("MEGA_").append(series).append("_P").append(n)
        for (v in q) sb.append('_').append(v)
        return sb.toString()
    }

    fun buildIfSupported(meshKey: String): MeshData? {
        if (!meshKey.startsWith("MEGA_")) return null
        val hit = cache[meshKey]
        if (hit != null) return hit
        val built: MeshData = try {
            buildInternal(meshKey)
        } catch (e: Exception) {
            genericTile()
        }
        val prev = cache.putIfAbsent(meshKey, built)
        return prev ?: built
    }

    private fun buildInternal(key: String): MeshData = when {
        key.startsWith("MEGA_SQ1_CORNER") -> sq1Corner()
        key.startsWith("MEGA_SQ1_EDGE") -> sq1Edge()
        key.startsWith("MEGA_SQ1_EQ") -> sq1Equator()
        key.startsWith("MEGA_SQ1_") -> sq1Corner()
        key.contains("CORE") -> coreMesh()
        key.startsWith("MEGA_GIGA_P") || key.startsWith("MEGA_PETA_P") -> {
            val poly = parsePolygon(key)
            if (poly == null) genericTile() else tileMesh(poly)
        }
        else -> genericTile()
    }

    private fun parsePolygon(key: String): List<FloatArray>? {
        val head = if (key.startsWith("MEGA_GIGA_P")) "MEGA_GIGA_P" else "MEGA_PETA_P"
        val tok = key.substring(head.length).split("_")
        val n = tok[0].toInt()
        if (n < 3 || tok.size != 1 + 2 * n) return null
        return List(n) { floatArrayOf(tok[1 + 2 * it].toInt() / 1000f, tok[2 + 2 * it].toInt() / 1000f) }
    }

    // ------------------------------------------------------------------
    // Square-1
    // ------------------------------------------------------------------

    private fun pt(r: Float, aDeg: Double): FloatArray {
        val a = Math.toRadians(aDeg)
        return floatArrayOf((r * cos(a)).toFloat(), (-r * sin(a)).toFloat())
    }

    /** Prisma ekstrusi poligon xz (y0..y1): tutup atas/bawah + sisi per rusuk dengan slot sendiri. */
    private fun prism(
        poly: List<FloatArray>, y0: Float, y1: Float,
        topSlot: Float, botSlot: Float, edgeSlots: FloatArray, us: Float
    ): MeshData {
        val acc = MegaAcc()
        val top = poly.map { floatArrayOf(it[0], y1, it[1]) }
        val bot = poly.map { floatArrayOf(it[0], y0, it[1]) }
        acc.flat(top, floatArrayOf(0f, 1f, 0f), topSlot, 1f, us)
        acc.flat(bot, floatArrayOf(0f, -1f, 0f), botSlot, 0.8f, us)
        var cx = 0f
        var cz = 0f
        for (p in poly) { cx += p[0]; cz += p[1] }
        cx /= poly.size
        cz /= poly.size
        for (i in poly.indices) {
            val j = (i + 1) % poly.size
            val ex = poly[j][0] - poly[i][0]
            val ez = poly[j][1] - poly[i][1]
            var nx = ez
            var nz = -ex
            val l = max(sqrt(nx * nx + nz * nz), 1e-6f)
            nx /= l
            nz /= l
            val mx = (poly[i][0] + poly[j][0]) * 0.5f - cx
            val mz = (poly[i][1] + poly[j][1]) * 0.5f - cz
            if (nx * mx + nz * mz < 0f) { nx = -nx; nz = -nz }
            acc.flat(listOf(bot[i], bot[j], top[j], top[i]), floatArrayOf(nx, 0f, nz), edgeSlots[i], 0.9f, us)
        }
        return acc.finish()
    }

    /** Corner: kite 60 derajat. Titik lokal: pusat, batas a=0, ujung a=30, batas a=60. */
    private fun sq1Corner(): MeshData = prism(
        listOf(floatArrayOf(0f, 0f), pt(RB, 0.0), pt(RT, 30.0), pt(RB, 60.0)),
        -0.5f, 0.5f, 0f, 1f, floatArrayOf(-1f, 2f, 3f, -1f), 0.5f
    )

    /** Edge: baji 30 derajat. */
    private fun sq1Edge(): MeshData = prism(
        listOf(floatArrayOf(0f, 0f), pt(RB, 0.0), pt(RB, 30.0)),
        -0.5f, 0.5f, 0f, 1f, floatArrayOf(-1f, 2f, -1f), 0.5f
    )

    /** Blok equator setengah-kotak (180 derajat), 3 sisi luar. */
    private fun sq1Equator(): MeshData = prism(
        listOf(pt(RB, 0.0), pt(RT, 30.0), pt(RT, 120.0), pt(RB, 180.0)),
        -0.5f, 0.5f, 1f, 1f, floatArrayOf(2f, 3f, 4f, -1f), 0.5f
    )

    // ------------------------------------------------------------------
    // Gigaminx / Petaminx
    // ------------------------------------------------------------------

    /** Ubin berbevel 1 langkah: papan tipis + chamfer; permukaan atas (y=0) = slot 0. */
    private fun tileMesh(poly: List<FloatArray>): MeshData {
        var avg = 0f
        for (p in poly) avg += sqrt(p[0] * p[0] + p[1] * p[1])
        avg = max(avg / poly.size, 0.01f)
        val g = (1f - 0.007f / avg).coerceIn(0.6f, 0.98f)
        val ch = (1f - 0.012f / avg).coerceIn(0.5f, 0.95f)
        val yBot = -0.07f
        val yMid = -0.012f
        val acc = MegaAcc()
        val outerB = poly.map { floatArrayOf(it[0] * g, yBot, it[1] * g) }
        val outerM = poly.map { floatArrayOf(it[0] * g, yMid, it[1] * g) }
        val inner = poly.map { floatArrayOf(it[0] * g * ch, 0f, it[1] * g * ch) }
        acc.flat(inner, floatArrayOf(0f, 1f, 0f), 0f, 1f, 2f)
        for (i in poly.indices) {
            val j = (i + 1) % poly.size
            val ex = poly[j][0] - poly[i][0]
            val ez = poly[j][1] - poly[i][1]
            var nx = ez
            var nz = -ex
            val l = max(sqrt(nx * nx + nz * nz), 1e-6f)
            nx /= l
            nz /= l
            val mx = (poly[i][0] + poly[j][0]) * 0.5f
            val mz = (poly[i][1] + poly[j][1]) * 0.5f
            if (nx * mx + nz * mz < 0f) { nx = -nx; nz = -nz }
            acc.flat(listOf(outerB[i], outerB[j], outerM[j], outerM[i]), floatArrayOf(nx, 0f, nz), -1f, 0.85f, 2f)
            acc.flat(
                listOf(outerM[i], outerM[j], inner[j], inner[i]),
                floatArrayOf(nx * 0.6f, 0.8f, nz * 0.6f), -1f, 0.95f, 2f
            )
        }
        return acc.finish()
    }

    private fun genericTile(): MeshData {
        val poly = List(5) { i ->
            val a = Math.toRadians(72.0 * i)
            floatArrayOf((0.15 * cos(a)).toFloat(), (0.15 * sin(a)).toFloat())
        }
        return tileMesh(poly)
    }

    /** Inti dodecahedron gelap doff sedikit di bawah permukaan ubin agar bagian dalam tidak bolong. */
    private fun coreMesh(): MeshData {
        val acc = MegaAcc()
        val k = 0.925f
        for (f in 0 until 12) {
            val n = MegaDodecaGeometry.normals[f]
            val pts = MegaDodecaGeometry.faceVertices[f].map { floatArrayOf(it.x * k, it.y * k, it.z * k) }
            acc.flat(pts, floatArrayOf(n.x, n.y, n.z), BevelMeshBuilder.SLOT_CORE, 1f, 0.5f)
        }
        return acc.finish()
    }
}
