package com.rubikstudio.pbr.render

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Mesh keping shape-mod (Akun 5): Ivy Cube, Redi Cube, Fisher Cube, Ghost Cube.
 *
 * Format meshKey: SMOD_<IVY|REDI|FISHER|GHOST>_<gx>_<gy>_<gz> dengan gx, gy, gz = 0..2
 * (koordinat sel grid 3x3 = indeks - 1; pitch 1 unit, setengah sisi kubus 1.5).
 * Origin mesh = pusat sel grid asal keping, sehingga orientasi awal keping = identitas.
 * Slot panel mengikuti FaceOrder: 0..5 = +X, -X, +Y, -Y, +Z, -Z; -1 = bodi gelap.
 * Layout vertex identik BevelMeshBuilder: position(3) normal(3) uv(2) faceSlot(1) creviceAo(1).
 */
object ShapeModMeshHelper {

    const val KEY_PREFIX = "SMOD_"
    const val KEY_IVY = "SMOD_IVY_"
    const val KEY_REDI = "SMOD_REDI_"
    const val KEY_FISHER = "SMOD_FISHER_"
    const val KEY_GHOST = "SMOD_GHOST_"

    private const val HALF = 1.5
    private const val IVY_ACTIVE_T = 2.4
    private const val IVY_STATIC_T = 3.4
    private const val REDI_T = 2.0
    private const val FISHER_CHAMFER = 0.30

    private const val BEVEL = 0.045
    private const val LIP = 0.07
    private const val LIFT = 0.014
    private const val EPS_IN = 1e-7
    private const val EPS_ON = 1e-6

    private val cache = ConcurrentHashMap<String, MeshData>()

    /** Mengembalikan mesh bila [meshKey] berawalan "SMOD_" dan valid; selain itu null. */
    fun buildIfSupported(meshKey: String): MeshData? {
        if (!meshKey.startsWith(KEY_PREFIX)) return null
        val hit = cache[meshKey]
        if (hit != null) return hit
        val built = buildInternal(meshKey) ?: return null
        val prev = cache.putIfAbsent(meshKey, built)
        return prev ?: built
    }

    /** Kosongkan cache (mis. saat konteks GL dibuat ulang). */
    fun clearCache() {
        cache.clear()
    }

    // ------------------------------------------------------------------
    // Struktur data
    // ------------------------------------------------------------------

    private class Pl(val nx: Double, val ny: Double, val nz: Double, val d: Double, val slot: Int)

    private class Solid(val verts: List<DoubleArray>, val faces: Array<IntArray?>)

    private class Lcg(var s: Int) {
        fun next(): Double {
            s = s * 1664525 + 1013904223
            return ((s ushr 8) and 0xFFFF) / 65535.0
        }
    }

    private class SmodAcc {
        private var vd = FloatArray(4096)
        private var vc = 0
        private var id = IntArray(4096)
        private var ic = 0

        fun vert(
            p: DoubleArray, n: DoubleArray, u: Double, v: Double, slot: Int, ao: Double
        ): Int {
            val st = BevelMeshBuilder.STRIDE_FLOATS
            val need = (vc + 1) * st
            if (need > vd.size) vd = vd.copyOf(max(need, vd.size * 2))
            val o = vc * st
            vd[o] = p[0].toFloat()
            vd[o + 1] = p[1].toFloat()
            vd[o + 2] = p[2].toFloat()
            vd[o + 3] = n[0].toFloat()
            vd[o + 4] = n[1].toFloat()
            vd[o + 5] = n[2].toFloat()
            vd[o + 6] = u.toFloat()
            vd[o + 7] = v.toFloat()
            vd[o + 8] = slot.toFloat()
            vd[o + 9] = ao.toFloat()
            return vc++
        }

        /** Segitiga dengan winding CCW terhadap normal petunjuk (nx, ny, nz). */
        fun tri(a: Int, b: Int, c: Int, n: DoubleArray) {
            val st = BevelMeshBuilder.STRIDE_FLOATS
            val ao = a * st
            val bo = b * st
            val co = c * st
            val e1x = (vd[bo] - vd[ao]).toDouble()
            val e1y = (vd[bo + 1] - vd[ao + 1]).toDouble()
            val e1z = (vd[bo + 2] - vd[ao + 2]).toDouble()
            val e2x = (vd[co] - vd[ao]).toDouble()
            val e2y = (vd[co + 1] - vd[ao + 1]).toDouble()
            val e2z = (vd[co + 2] - vd[ao + 2]).toDouble()
            val cx = e1y * e2z - e1z * e2y
            val cy = e1z * e2x - e1x * e2z
            val cz = e1x * e2y - e1y * e2x
            if (cx * cx + cy * cy + cz * cz < 1e-14) return
            if (ic + 3 > id.size) id = id.copyOf(id.size * 2)
            if (cx * n[0] + cy * n[1] + cz * n[2] < 0.0) {
                id[ic++] = a
                id[ic++] = c
                id[ic++] = b
            } else {
                id[ic++] = a
                id[ic++] = b
                id[ic++] = c
            }
        }

        fun quad(a: Int, b: Int, c: Int, d: Int, n: DoubleArray) {
            tri(a, b, c, n)
            tri(a, c, d, n)
        }

        fun finish(): MeshData {
            val st = BevelMeshBuilder.STRIDE_FLOATS
            val v = vd.copyOf(vc * st)
            val i = id.copyOf(ic)
            val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
            val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (k in 0 until vc) {
                for (a in 0 until 3) {
                    val x = v[k * st + a]
                    if (x < mn[a]) mn[a] = x
                    if (x > mx[a]) mx[a] = x
                }
            }
            if (vc == 0) {
                for (a in 0 until 3) {
                    mn[a] = 0f
                    mx[a] = 0f
                }
            }
            return MeshData(v, i, mn, mx, false)
        }
    }

    // ------------------------------------------------------------------
    // Helper vektor DoubleArray(3)
    // ------------------------------------------------------------------

    private fun vSub(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
    private fun vAdd(a: DoubleArray, b: DoubleArray) = doubleArrayOf(a[0] + b[0], a[1] + b[1], a[2] + b[2])
    private fun vMul(a: DoubleArray, s: Double) = doubleArrayOf(a[0] * s, a[1] * s, a[2] * s)
    private fun vDot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun vCross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
    )

    private fun vLen(a: DoubleArray) = sqrt(vDot(a, a))

    private fun vNorm(a: DoubleArray): DoubleArray {
        val l = vLen(a)
        return if (l < 1e-12) doubleArrayOf(0.0, 1.0, 0.0) else vMul(a, 1.0 / l)
    }

    private fun vMean(list: List<DoubleArray>): DoubleArray {
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        for (p in list) {
            sx += p[0]
            sy += p[1]
            sz += p[2]
        }
        val n = max(list.size, 1).toDouble()
        return doubleArrayOf(sx / n, sy / n, sz / n)
    }

    /** Basis ortonormal (t1, t2) dengan t1 x t2 = n sehingga sudut naik = CCW dilihat dari luar. */
    private fun basis(n: DoubleArray): Array<DoubleArray> {
        val ref = if (abs(n[1]) < 0.9) doubleArrayOf(0.0, 1.0, 0.0) else doubleArrayOf(1.0, 0.0, 0.0)
        val t1 = vNorm(vCross(ref, n))
        val t2 = vCross(n, t1)
        return arrayOf(t1, t2)
    }

    // ------------------------------------------------------------------
    // Definisi bidang keping
    // ------------------------------------------------------------------

    /** Bidang n . x <= dWorld (koordinat puzzle) dilokalkan ke origin [o] dan dinormalkan. */
    private fun mk(o: DoubleArray, nx: Double, ny: Double, nz: Double, dWorld: Double, slot: Int): Pl {
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        val ux = nx / l
        val uy = ny / l
        val uz = nz / l
        return Pl(ux, uy, uz, dWorld / l - (ux * o[0] + uy * o[1] + uz * o[2]), slot)
    }

    /** Bidang yang sudah dalam koordinat lokal. */
    private fun mkLocal(nx: Double, ny: Double, nz: Double, dLocal: Double, slot: Int): Pl {
        val l = sqrt(nx * nx + ny * ny + nz * nz)
        return Pl(nx / l, ny / l, nz / l, dLocal / l, slot)
    }

    private fun addCube(out: MutableList<Pl>, o: DoubleArray) {
        out.add(mk(o, 1.0, 0.0, 0.0, HALF, 0))
        out.add(mk(o, -1.0, 0.0, 0.0, HALF, 1))
        out.add(mk(o, 0.0, 1.0, 0.0, HALF, 2))
        out.add(mk(o, 0.0, -1.0, 0.0, HALF, 3))
        out.add(mk(o, 0.0, 0.0, 1.0, HALF, 4))
        out.add(mk(o, 0.0, 0.0, -1.0, HALF, 5))
    }

    private fun allCorners(): List<IntArray> {
        val out = ArrayList<IntArray>(8)
        for (sx in intArrayOf(1, -1)) for (sy in intArrayOf(1, -1)) for (sz in intArrayOf(1, -1)) {
            out.add(intArrayOf(sx, sy, sz))
        }
        return out
    }

    private fun ivyPlanes(c: IntArray, o: DoubleArray): List<Pl>? {
        val nzc = c.count { it != 0 }
        val act = ArrayList<IntArray>()
        val sta = ArrayList<IntArray>()
        for (s in allCorners()) {
            if (s[0] * s[1] * s[2] > 0) act.add(s) else sta.add(s)
        }
        val out = ArrayList<Pl>()
        addCube(out, o)
        when (nzc) {
            3 -> {
                if (c[0] * c[1] * c[2] > 0) {
                    out.add(mk(o, -c[0].toDouble(), -c[1].toDouble(), -c[2].toDouble(), -IVY_ACTIVE_T, -1))
                    for (t in sta) {
                        out.add(mk(o, t[0].toDouble(), t[1].toDouble(), t[2].toDouble(), IVY_STATIC_T, -1))
                    }
                } else {
                    out.add(mk(o, -c[0].toDouble(), -c[1].toDouble(), -c[2].toDouble(), -IVY_STATIC_T, -1))
                }
            }
            1 -> {
                var a = 0
                for (i in 0..2) if (c[i] != 0) a = i
                val sg = c[a].toDouble()
                for (b in 0..2) {
                    if (b == a) continue
                    for (sb in intArrayOf(1, -1)) {
                        val n = DoubleArray(3)
                        n[a] = -sg
                        n[b] = sb.toDouble()
                        out.add(mk(o, n[0], n[1], n[2], 0.0, -1))
                    }
                }
                for (s in act) {
                    out.add(mk(o, s[0].toDouble(), s[1].toDouble(), s[2].toDouble(), IVY_ACTIVE_T, -1))
                }
                for (t in sta) {
                    out.add(mk(o, t[0].toDouble(), t[1].toDouble(), t[2].toDouble(), IVY_STATIC_T, -1))
                }
            }
            else -> return null
        }
        return out
    }

    private fun rediPlanes(c: IntArray, o: DoubleArray): List<Pl>? {
        val nzc = c.count { it != 0 }
        val out = ArrayList<Pl>()
        addCube(out, o)
        when (nzc) {
            3 -> {
                out.add(mk(o, -c[0].toDouble(), -c[1].toDouble(), -c[2].toDouble(), -REDI_T, -1))
                for (axis in 0..2) {
                    val n = intArrayOf(c[0], c[1], c[2])
                    n[axis] = -n[axis]
                    out.add(mk(o, n[0].toDouble(), n[1].toDouble(), n[2].toDouble(), REDI_T, -1))
                }
            }
            2 -> {
                var zero = 0
                for (i in 0..2) if (c[i] == 0) zero = i
                for (sg in intArrayOf(1, -1)) {
                    val s = intArrayOf(c[0], c[1], c[2])
                    s[zero] = sg
                    out.add(mk(o, -s[0].toDouble(), -s[1].toDouble(), -s[2].toDouble(), -REDI_T, -1))
                }
            }
            0 -> {
                for (s in allCorners()) {
                    out.add(mk(o, s[0].toDouble(), s[1].toDouble(), s[2].toDouble(), REDI_T, -1))
                }
            }
            else -> return null
        }
        return out
    }

    /** Kotak sel 1x1x1 (lokal) dengan panel hanya pada sisi yang menghadap luar kubus besar. */
    private fun addCell(out: MutableList<Pl>, c: IntArray) {
        for (a in 0..2) {
            val pos = DoubleArray(3)
            val neg = DoubleArray(3)
            pos[a] = 1.0
            neg[a] = -1.0
            val outerPos = c[a] == 1
            val outerNeg = c[a] == -1
            out.add(mkLocal(pos[0], pos[1], pos[2], 0.5, if (outerPos) a * 2 else -1))
            out.add(mkLocal(neg[0], neg[1], neg[2], 0.5, if (outerNeg) a * 2 + 1 else -1))
        }
    }

    private fun fisherPlanes(c: IntArray): List<Pl>? {
        val nzc = c.count { it != 0 }
        if (nzc == 0) return null
        val out = ArrayList<Pl>()
        addCell(out, c)
        // Pemotongan vertikal 45 derajat pada rusuk tegak terluar: keping jadi prisma trapesium.
        if (c[0] != 0 && c[2] != 0) {
            val slot = if (c[0] > 0) 0 else 1
            out.add(mkLocal(c[0].toDouble(), 0.0, c[2].toDouble(), 1.0 - FISHER_CHAMFER, slot))
        }
        return out
    }

    private fun ghostPlanes(g: IntArray, c: IntArray): List<Pl>? {
        val nzc = c.count { it != 0 }
        if (nzc == 0) return null
        val out = ArrayList<Pl>()
        addCell(out, c)
        val rng = Lcg((g[0] * 73856093) xor (g[1] * 19349663) xor (g[2] * 83492791) xor 0x5bd1e995)
        val cuts = if (nzc == 1) 1 else 2
        for (i in 0 until cuts) {
            val b = DoubleArray(3)
            for (a in 0..2) {
                b[a] = if (c[a] != 0) c[a] * (1.0 + 0.35 * (rng.next() - 0.5)) else (rng.next() - 0.5) * 1.1
            }
            val n = vNorm(b)
            val maxV = 0.5 * (abs(n[0]) + abs(n[1]) + abs(n[2]))
            val depth = if (nzc == 1) 0.10 + 0.14 * rng.next() else 0.20 + 0.22 * rng.next()
            out.add(mkLocal(n[0], n[1], n[2], maxV - depth, -1))
        }
        return out
    }

    private fun buildInternal(key: String): MeshData? {
        val family: Int
        val rest: String
        when {
            key.startsWith(KEY_IVY) -> {
                family = 0
                rest = key.substring(KEY_IVY.length)
            }
            key.startsWith(KEY_REDI) -> {
                family = 1
                rest = key.substring(KEY_REDI.length)
            }
            key.startsWith(KEY_FISHER) -> {
                family = 2
                rest = key.substring(KEY_FISHER.length)
            }
            key.startsWith(KEY_GHOST) -> {
                family = 3
                rest = key.substring(KEY_GHOST.length)
            }
            else -> return null
        }
        val parts = rest.split("_")
        if (parts.size != 3) return null
        val g = IntArray(3)
        for (i in 0..2) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v < 0 || v > 2) return null
            g[i] = v
        }
        val c = intArrayOf(g[0] - 1, g[1] - 1, g[2] - 1)
        val o = doubleArrayOf(c[0].toDouble(), c[1].toDouble(), c[2].toDouble())
        val planes: List<Pl> = when (family) {
            0 -> ivyPlanes(c, o)
            1 -> rediPlanes(c, o)
            2 -> fisherPlanes(c)
            else -> ghostPlanes(g, c)
        } ?: return null
        return emitSolid(planes)
    }

    // ------------------------------------------------------------------
    // Pemecah polihedron konveks dari bidang n . x <= d
    // ------------------------------------------------------------------

    private fun solve(planes: List<Pl>): Solid? {
        val verts = ArrayList<DoubleArray>()
        val m = planes.size
        for (i in 0 until m) {
            val a = planes[i]
            for (j in i + 1 until m) {
                val b = planes[j]
                for (k in j + 1 until m) {
                    val c = planes[k]
                    val cx = b.ny * c.nz - b.nz * c.ny
                    val cy = b.nz * c.nx - b.nx * c.nz
                    val cz = b.nx * c.ny - b.ny * c.nx
                    val det = a.nx * cx + a.ny * cy + a.nz * cz
                    if (abs(det) < 1e-9) continue
                    val dx = c.ny * a.nz - c.nz * a.ny
                    val dy = c.nz * a.nx - c.nx * a.nz
                    val dz = c.nx * a.ny - c.ny * a.nx
                    val ex = a.ny * b.nz - a.nz * b.ny
                    val ey = a.nz * b.nx - a.nx * b.nz
                    val ez = a.nx * b.ny - a.ny * b.nx
                    val px = (a.d * cx + b.d * dx + c.d * ex) / det
                    val py = (a.d * cy + b.d * dy + c.d * ey) / det
                    val pz = (a.d * cz + b.d * dz + c.d * ez) / det
                    var inside = true
                    for (q in 0 until m) {
                        val pq = planes[q]
                        if (pq.nx * px + pq.ny * py + pq.nz * pz > pq.d + EPS_IN) {
                            inside = false
                            break
                        }
                    }
                    if (!inside) continue
                    var dup = false
                    for (ex2 in verts) {
                        val ddx = ex2[0] - px
                        val ddy = ex2[1] - py
                        val ddz = ex2[2] - pz
                        if (ddx * ddx + ddy * ddy + ddz * ddz < 1e-12) {
                            dup = true
                            break
                        }
                    }
                    if (!dup) verts.add(doubleArrayOf(px, py, pz))
                }
            }
        }
        if (verts.size < 4) return null

        val faces = arrayOfNulls<IntArray>(m)
        for (q in 0 until m) {
            val pq = planes[q]
            val on = ArrayList<Int>()
            for (vi in verts.indices) {
                val v = verts[vi]
                if (abs(pq.nx * v[0] + pq.ny * v[1] + pq.nz * v[2] - pq.d) < EPS_ON) on.add(vi)
            }
            if (on.size < 3) continue
            val n = doubleArrayOf(pq.nx, pq.ny, pq.nz)
            val cen = vMean(on.map { verts[it] })
            val bs = basis(n)
            val sorted = on.sortedBy { idx ->
                val rel = vSub(verts[idx], cen)
                atan2(vDot(rel, bs[1]), vDot(rel, bs[0]))
            }
            faces[q] = sorted.toIntArray()
        }
        return Solid(verts, faces)
    }

    // ------------------------------------------------------------------
    // Emisi mesh berbevel: erosi bidang sebesar BEVEL lalu geser keluar (chamfer datar)
    // ------------------------------------------------------------------

    private fun emitSolid(planes: List<Pl>): MeshData? {
        val shrunk = planes.map { Pl(it.nx, it.ny, it.nz, it.d - BEVEL, it.slot) }
        val solid = solve(shrunk) ?: return null
        val nv = solid.verts.size
        val acc = SmodAcc()

        val edgeOwner = HashMap<Long, Int>()
        val vertFaces = Array(nv) { ArrayList<Int>() }
        for (f in shrunk.indices) {
            val r = solid.faces[f] ?: continue
            for (i in r.indices) {
                val a = r[i]
                val b = r[(i + 1) % r.size]
                edgeOwner[a.toLong() * nv + b] = f
                vertFaces[a].add(f)
            }
        }

        fun off(vi: Int, f: Int): DoubleArray {
            val p = shrunk[f]
            val v = solid.verts[vi]
            return doubleArrayOf(v[0] + p.nx * BEVEL, v[1] + p.ny * BEVEL, v[2] + p.nz * BEVEL)
        }

        // Panel datar (stiker timbul bila slot >= 0).
        for (f in shrunk.indices) {
            val r = solid.faces[f] ?: continue
            val ring = ArrayList<DoubleArray>(r.size)
            for (vi in r) ring.add(off(vi, f))
            emitFace(acc, ring, shrunk[f])
        }

        // Chamfer antar-panel.
        for (f in shrunk.indices) {
            val r = solid.faces[f] ?: continue
            val pf = shrunk[f]
            for (i in r.indices) {
                val a = r[i]
                val b = r[(i + 1) % r.size]
                if (a > b) continue
                val g = edgeOwner[b.toLong() * nv + a] ?: continue
                if (g == f) continue
                val pg = shrunk[g]
                val a1 = off(a, f)
                val b1 = off(b, f)
                val b2 = off(b, g)
                val a2 = off(a, g)
                val nn = vNorm(doubleArrayOf(pf.nx + pg.nx, pf.ny + pg.ny, pf.nz + pg.nz))
                val i0 = acc.vert(a1, nn, 0.5, 0.5, -1, 0.80)
                val i1 = acc.vert(b1, nn, 0.5, 0.5, -1, 0.80)
                val i2 = acc.vert(b2, nn, 0.5, 0.5, -1, 0.80)
                val i3 = acc.vert(a2, nn, 0.5, 0.5, -1, 0.80)
                acc.quad(i0, i1, i2, i3, nn)
            }
        }

        // Tutup sudut (cap) pada tiap vertex.
        for (vi in 0 until nv) {
            val fl = vertFaces[vi]
            if (fl.size < 3) continue
            var ax = doubleArrayOf(0.0, 0.0, 0.0)
            for (f in fl) ax = vAdd(ax, doubleArrayOf(shrunk[f].nx, shrunk[f].ny, shrunk[f].nz))
            val axis = vNorm(ax)
            val bs = basis(axis)
            val sorted = fl.sortedBy { f ->
                val nf = doubleArrayOf(shrunk[f].nx, shrunk[f].ny, shrunk[f].nz)
                atan2(vDot(nf, bs[1]), vDot(nf, bs[0]))
            }
            val pts = sorted.map { off(vi, it) }
            val cen = vMean(pts)
            val ci = acc.vert(cen, axis, 0.5, 0.5, -1, 0.80)
            val idx = IntArray(pts.size) { acc.vert(pts[it], axis, 0.5, 0.5, -1, 0.80) }
            for (i in idx.indices) {
                acc.tri(ci, idx[i], idx[(i + 1) % idx.size], axis)
            }
        }
        return acc.finish()
    }

    /** Inset poligon konveks (CCW dari luar) sebesar [lip]; null bila terlalu kecil. */
    private fun inset(ring: List<DoubleArray>, n: DoubleArray, lip: Double): List<DoubleArray>? {
        val m = ring.size
        val inward = ArrayList<DoubleArray>(m)
        for (i in 0 until m) {
            val e = vSub(ring[(i + 1) % m], ring[i])
            if (vLen(e) < 1e-6) return null
            inward.add(vNorm(vCross(n, e)))
        }
        val out = ArrayList<DoubleArray>(m)
        for (i in 0 until m) {
            val m1 = inward[(i + m - 1) % m]
            val m2 = inward[i]
            val den = max(1.0 + vDot(m1, m2), 0.2)
            out.add(vAdd(ring[i], vMul(vAdd(m1, m2), lip / den)))
        }
        for (q in out) {
            for (j in 0 until m) {
                if (vDot(vSub(q, ring[j]), inward[j]) < lip * 0.8) return null
            }
        }
        return out
    }

    private fun emitFace(acc: SmodAcc, ring: List<DoubleArray>, pl: Pl) {
        val n = doubleArrayOf(pl.nx, pl.ny, pl.nz)
        val m = ring.size
        if (m < 3) return
        val cen = vMean(ring)
        val bs = basis(n)
        var ext = 1e-6
        for (p in ring) ext = max(ext, vLen(vSub(p, cen)))
        val inv = 1.0 / (2.0 * ext)

        fun uOf(p: DoubleArray) = vDot(vSub(p, cen), bs[0]) * inv + 0.5
        fun vOf(p: DoubleArray) = vDot(vSub(p, cen), bs[1]) * inv + 0.5

        val inner = if (pl.slot >= 0) inset(ring, n, LIP) else null
        if (inner == null) {
            val ci = acc.vert(cen, n, 0.5, 0.5, pl.slot, 1.0)
            val idx = IntArray(m) { acc.vert(ring[it], n, uOf(ring[it]), vOf(ring[it]), pl.slot, 1.0) }
            for (i in 0 until m) acc.tri(ci, idx[i], idx[(i + 1) % m], n)
            return
        }

        // Cincin bodi gelap antara tepi panel dan bibir stiker.
        val outerIdx = IntArray(m) { acc.vert(ring[it], n, uOf(ring[it]), vOf(ring[it]), -1, 0.90) }
        val innerIdx = IntArray(m) { acc.vert(inner[it], n, uOf(inner[it]), vOf(inner[it]), -1, 0.90) }
        for (i in 0 until m) {
            val j = (i + 1) % m
            acc.quad(outerIdx[i], outerIdx[j], innerIdx[j], innerIdx[i], n)
        }

        // Dinding miring stiker.
        val liftV = vMul(n, LIFT)
        val tops = ArrayList<DoubleArray>(m)
        for (p in inner) tops.add(vAdd(p, liftV))
        for (i in 0 until m) {
            val j = (i + 1) % m
            val e = vSub(inner[j], inner[i])
            val outward = vMul(vNorm(vCross(n, e)), -1.0)
            val sn = vNorm(vAdd(vMul(outward, 0.7), vMul(n, 0.7)))
            val b0 = acc.vert(inner[i], sn, uOf(inner[i]), vOf(inner[i]), pl.slot, 0.80)
            val b1 = acc.vert(inner[j], sn, uOf(inner[j]), vOf(inner[j]), pl.slot, 0.80)
            val t1 = acc.vert(tops[j], sn, uOf(inner[j]), vOf(inner[j]), pl.slot, 0.95)
            val t0 = acc.vert(tops[i], sn, uOf(inner[i]), vOf(inner[i]), pl.slot, 0.95)
            acc.quad(b0, b1, t1, t0, sn)
        }

        // Permukaan atas stiker.
        val topCen = vAdd(cen, liftV)
        val ci = acc.vert(topCen, n, 0.5, 0.5, pl.slot, 1.0)
        val topIdx = IntArray(m) { acc.vert(tops[it], n, uOf(inner[it]), vOf(inner[it]), pl.slot, 1.0) }
        for (i in 0 until m) acc.tri(ci, topIdx[i], topIdx[(i + 1) % m], n)
    }
}
