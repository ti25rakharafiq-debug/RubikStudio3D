package com.rubikstudio.pbr.render

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Data mesh CPU (interleaved): position(3) normal(3) uv(2) faceSlot(1) creviceAo(1) = 10 float.
 * faceSlot: 0..11 = panel stiker/kaca, -1 = bodi, -2 = inti hitam doff, -3 = cincin emas, -4 = cincin krom.
 */
class MeshData(
    val vertices: FloatArray,
    val indices: IntArray,
    val boundsMin: FloatArray,
    val boundsMax: FloatArray,
    val snapNormalToAxis: Boolean
) {
    val triangleCount: Int get() = indices.size / 3
}

private const val S = BevelMeshBuilder.STRIDE_FLOATS
private val PIF: Float = Math.PI.toFloat()

private val FACE_N = arrayOf(
    floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f),
    floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f),
    floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f)
)
private val FACE_U = arrayOf(
    floatArrayOf(0f, 0f, -1f), floatArrayOf(0f, 0f, 1f),
    floatArrayOf(1f, 0f, 0f), floatArrayOf(1f, 0f, 0f),
    floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f)
)
private val FACE_V = arrayOf(
    floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 1f, 0f),
    floatArrayOf(0f, 0f, -1f), floatArrayOf(0f, 0f, 1f),
    floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 1f, 0f)
)

// ---------- helper vektor FloatArray(3) ----------
private fun vSub(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] - b[0], a[1] - b[1], a[2] - b[2])
private fun vAdd(a: FloatArray, b: FloatArray) = floatArrayOf(a[0] + b[0], a[1] + b[1], a[2] + b[2])
private fun vMul(a: FloatArray, s: Float) = floatArrayOf(a[0] * s, a[1] * s, a[2] * s)
private fun vDot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
private fun vCross(a: FloatArray, b: FloatArray) = floatArrayOf(
    a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
)
private fun vLen(a: FloatArray) = sqrt(vDot(a, a))
private fun vNorm(a: FloatArray): FloatArray {
    val l = vLen(a)
    return if (l < 1e-8f) floatArrayOf(0f, 1f, 0f) else vMul(a, 1f / l)
}
private fun vMean(list: List<FloatArray>): FloatArray {
    var sx = 0f; var sy = 0f; var sz = 0f
    for (p in list) { sx += p[0]; sy += p[1]; sz += p[2] }
    val n = max(list.size, 1).toFloat()
    return floatArrayOf(sx / n, sy / n, sz / n)
}
private fun newell(p: List<FloatArray>): FloatArray {
    var nx = 0f; var ny = 0f; var nz = 0f
    for (i in p.indices) {
        val c = p[i]; val n = p[(i + 1) % p.size]
        nx += (c[1] - n[1]) * (c[2] + n[2])
        ny += (c[2] - n[2]) * (c[0] + n[0])
        nz += (c[0] - n[0]) * (c[1] + n[1])
    }
    return floatArrayOf(nx, ny, nz)
}

/** Akumulator vertex/index dengan winding otomatis (dikoreksi terhadap normal vertex). */
private class Acc {
    private var vd = FloatArray(8192)
    private var vc = 0
    private var id = IntArray(8192)
    private var ic = 0
    val vertexCount: Int get() = vc

    fun vert(
        px: Float, py: Float, pz: Float,
        nx: Float, ny: Float, nz: Float,
        u: Float, v: Float, slot: Float, ao: Float
    ): Int {
        val need = (vc + 1) * S
        if (need > vd.size) vd = vd.copyOf(max(need, vd.size * 2))
        val o = vc * S
        vd[o] = px; vd[o + 1] = py; vd[o + 2] = pz
        vd[o + 3] = nx; vd[o + 4] = ny; vd[o + 5] = nz
        vd[o + 6] = u; vd[o + 7] = v
        vd[o + 8] = slot; vd[o + 9] = ao
        return vc++
    }

    private fun push(a: Int, b: Int, c: Int) {
        if (ic + 3 > id.size) id = id.copyOf(id.size * 2)
        id[ic++] = a; id[ic++] = b; id[ic++] = c
    }

    fun tri(a: Int, b: Int, c: Int) {
        val ao = a * S; val bo = b * S; val co = c * S
        val e1x = vd[bo] - vd[ao]; val e1y = vd[bo + 1] - vd[ao + 1]; val e1z = vd[bo + 2] - vd[ao + 2]
        val e2x = vd[co] - vd[ao]; val e2y = vd[co + 1] - vd[ao + 1]; val e2z = vd[co + 2] - vd[ao + 2]
        val cx = e1y * e2z - e1z * e2y
        val cy = e1z * e2x - e1x * e2z
        val cz = e1x * e2y - e1y * e2x
        val sx = vd[ao + 3] + vd[bo + 3] + vd[co + 3]
        val sy = vd[ao + 4] + vd[bo + 4] + vd[co + 4]
        val sz = vd[ao + 5] + vd[bo + 5] + vd[co + 5]
        if (cx * sx + cy * sy + cz * sz < 0f) push(a, c, b) else push(a, b, c)
    }

    /** Geser vertex menjauhi pusat: ukuran berubah, lebar bevel & bibir stiker tetap. */
    fun stretch(d: FloatArray) {
        for (k in 0 until vc) for (a in 0 until 3) {
            val i = k * S + a
            if (vd[i] > 0.01f) vd[i] += d[a] else if (vd[i] < -0.01f) vd[i] -= d[a]
        }
    }

    fun quad(a: Int, b: Int, c: Int, d: Int) { tri(a, b, c); tri(a, c, d) }

    fun finish(snap: Boolean): MeshData {
        val v = vd.copyOf(vc * S)
        val i = id.copyOf(ic)
        val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (k in 0 until vc) {
            for (a in 0 until 3) {
                val x = v[k * S + a]
                if (x < mn[a]) mn[a] = x
                if (x > mx[a]) mx[a] = x
            }
        }
        if (vc == 0) { for (a in 0 until 3) { mn[a] = 0f; mx[a] = 0f } }
        return MeshData(v, i, mn, mx, snap)
    }
}

object BevelMeshBuilder {
    const val STRIDE_FLOATS = 10
    const val STRIDE_BYTES = STRIDE_FLOATS * 4
    const val OFFSET_POSITION_BYTES = 0
    const val OFFSET_NORMAL_BYTES = 12
    const val OFFSET_UV_BYTES = 24
    const val OFFSET_SLOT_BYTES = 32
    const val OFFSET_AO_BYTES = 36

    const val SLOT_BODY = -1f
    const val SLOT_CORE = -2f
    const val SLOT_GOLD = -3f
    const val SLOT_CHROME = -4f

    const val KEY_INNER_CORE = "INNER_CORE"

    val ALL_KEYS: List<String> = listOf(
        "CUBE_BEVEL", "WINDMILL_WEDGE", "SPHERE_PATCH", "TETRA_PIECE",
        "MORPHIX_PIECE", "SKEWB_PIECE", "DODECA_PIECE", KEY_INNER_CORE
    )

    /**
     * Layout slot per mesh:
     *  CUBE_BEVEL / SPHERE_PATCH : 0:+X 1:-X 2:+Y 3:-Y 4:+Z 5:-Z
     *  WINDMILL_WEDGE : 0:cap +Z, 1:cap -Z, 2:bawah -Y, 3:kiri -X, 4:diagonal 45°
     *  TETRA_PIECE / MORPHIX_PIECE : 0..3 = 4 sisi (kombinasi vertex 012,013,023,123)
     *  SKEWB_PIECE : 0 = berlian atas, 1..4 = sisi miring, 5 = alas
     *  DODECA_PIECE : 0 = pentagon atas, 1..5 = sisi, 6 = alas
     * Slot tanpa warna dari FaceColor dirender sebagai bodi.
     */
    fun build(meshKey: String): MeshData {
        val acc = Acc()
        var snap = false
        when (meshKey) {
            "CUBE_BEVEL" -> { buildCubeBevel(acc); snap = true }
            "SPHERE_PATCH" -> { buildSpherePatch(acc); snap = true }
            "WINDMILL_WEDGE" -> buildWindmill(acc)
            "TETRA_PIECE" -> buildTetra(acc)
            "MORPHIX_PIECE" -> buildMorphix(acc)
            "SKEWB_PIECE" -> buildSkewb(acc)
            "DODECA_PIECE" -> buildDodeca(acc)
            KEY_INNER_CORE -> buildInnerCore(acc)
            else -> {
                buildCubeBevel(acc); snap = true
                if (meshKey.startsWith("BOX_BEVEL_")) {
                    val s = meshKey.removePrefix("BOX_BEVEL_").split("_").map { it.toInt() / 100f }
                    acc.stretch(FloatArray(3) { (s[it] - 1f) / 2f })
                }
            }
        }
        return acc.finish(snap)
    }

    // ------------------------------------------------------------------
    // Kubus berbevel: bodi rounded-box (bevel 45° bulat halus) + 6 panel timbul
    // ------------------------------------------------------------------
    private fun buildCubeBevel(acc: Acc) {
        for (f in 0 until 6) {
            roundedFace(acc, f, 0.5f, 0.11f, 4, 1, 0f, -1f)
            stickerPlate(acc, f, 0.5f, 0.375f, 0.075f, 0.018f, 0.016f, 5)
        }
    }

    private fun buildSpherePatch(acc: Acc) {
        for (f in 0 until 6) {
            roundedFace(acc, f, 0.5f, 0.12f, 4, 6, 0.09f, f.toFloat())
        }
    }

    private fun gridLines(h: Float, r: Float, seg: Int, flatDiv: Int): FloatArray {
        val inner = h - r
        val out = ArrayList<Float>()
        for (k in seg downTo 0) out.add(-(inner + r * tan(0.7853982f * k / seg)))
        for (j in 1 until flatDiv) out.add(-inner + 2f * inner * j / flatDiv)
        for (k in 0..seg) out.add(inner + r * tan(0.7853982f * k / seg))
        return out.toFloatArray()
    }

    private fun roundedFace(
        acc: Acc, f: Int, h: Float, r: Float, seg: Int, flatDiv: Int,
        dome: Float, centerSlot: Float
    ) {
        val n = FACE_N[f]; val u = FACE_U[f]; val v = FACE_V[f]
        val inner = h - r
        val lines = gridLines(h, r, seg, flatDiv)
        val cnt = lines.size
        val passes = if (centerSlot < 0f) 1 else 2
        for (pass in 0 until passes) {
            val slot = if (pass == 0) -1f else centerSlot
            val base = acc.vertexCount
            for (j in 0 until cnt) {
                for (i in 0 until cnt) {
                    val a = lines[i]; val b = lines[j]
                    val px = n[0] * h + u[0] * a + v[0] * b
                    val py = n[1] * h + u[1] * a + v[1] * b
                    val pz = n[2] * h + u[2] * a + v[2] * b
                    val ix = px.coerceIn(-inner, inner)
                    val iy = py.coerceIn(-inner, inner)
                    val iz = pz.coerceIn(-inner, inner)
                    var dx = px - ix; var dy = py - iy; var dz = pz - iz
                    val dl = max(sqrt(dx * dx + dy * dy + dz * dz), 1e-6f)
                    dx /= dl; dy /= dl; dz /= dl
                    var posx = ix + dx * r
                    var posy = iy + dy * r
                    var posz = iz + dz * r
                    var fnx = dx; var fny = dy; var fnz = dz
                    if (dome > 0f) {
                        val uu = a.coerceIn(-inner, inner) / inner
                        val vv = b.coerceIn(-inner, inner) / inner
                        val bulge = dome * (1f - uu * uu) * (1f - vv * vv)
                        posx += dx * bulge; posy += dy * bulge; posz += dz * bulge
                        val inFlat = abs(a) <= inner + 1e-5f && abs(b) <= inner + 1e-5f
                        if (inFlat) {
                            val dBu = -2f * dome * uu / inner * (1f - vv * vv)
                            val dBv = -2f * dome * vv / inner * (1f - uu * uu)
                            val tx = dx - u[0] * dBu - v[0] * dBv
                            val ty = dy - u[1] * dBu - v[1] * dBv
                            val tz = dz - u[2] * dBu - v[2] * dBv
                            val tl = max(sqrt(tx * tx + ty * ty + tz * tz), 1e-6f)
                            fnx = tx / tl; fny = ty / tl; fnz = tz / tl
                        }
                    }
                    val eu = max(abs(a) - inner, 0f) / r
                    val ev = max(abs(b) - inner, 0f) / r
                    val e = min(max(eu, ev), 1f)
                    val ao = 1f - 0.62f * e.pow(1.6f)
                    acc.vert(posx, posy, posz, fnx, fny, fnz, a / (2f * h) + 0.5f, b / (2f * h) + 0.5f, slot, ao)
                }
            }
            for (j in 0 until cnt - 1) {
                for (i in 0 until cnt - 1) {
                    val central = i >= seg && i < seg + flatDiv && j >= seg && j < seg + flatDiv
                    val draw = if (passes == 1) true else if (pass == 0) !central else central
                    if (!draw) continue
                    val a = base + j * cnt + i
                    acc.quad(a, a + 1, a + 1 + cnt, a + cnt)
                }
            }
        }
    }

    /** Panel stiker/kaca timbul tipis berpinggir miring, sudut membulat. */
    private fun stickerPlate(
        acc: Acc, f: Int, h: Float, s: Float, cr: Float,
        lift: Float, bevel: Float, cornerSeg: Int
    ) {
        val n = FACE_N[f]; val u = FACE_U[f]; val v = FACE_V[f]
        val signs = arrayOf(
            floatArrayOf(1f, 1f), floatArrayOf(-1f, 1f),
            floatArrayOf(-1f, -1f), floatArrayOf(1f, -1f)
        )
        val pts = ArrayList<FloatArray>()
        for (c in 0 until 4) {
            val ccx = signs[c][0] * (s - cr)
            val ccy = signs[c][1] * (s - cr)
            for (k in 0..cornerSeg) {
                val ang = (c * 90f + 90f * k / cornerSeg) * PIF / 180f
                pts.add(floatArrayOf(ccx, ccy, cos(ang), sin(ang)))
            }
        }
        val m = pts.size
        fun place(x: Float, y: Float, z: Float) = floatArrayOf(
            n[0] * z + u[0] * x + v[0] * y,
            n[1] * z + u[1] * x + v[1] * y,
            n[2] * z + u[2] * x + v[2] * y
        )
        val zTop = h + lift
        val zBot = h - 0.003f
        val c0 = place(0f, 0f, zTop)
        val centerIdx = acc.vert(c0[0], c0[1], c0[2], n[0], n[1], n[2], 0.5f, 0.5f, f.toFloat(), 1f)
        val top = IntArray(m)
        val skTop = IntArray(m)
        val skBot = IntArray(m)
        for (i in 0 until m) {
            val p = pts[i]
            val tx = p[0] + (cr - bevel) * p[2]
            val ty = p[1] + (cr - bevel) * p[3]
            val tp = place(tx, ty, zTop)
            top[i] = acc.vert(tp[0], tp[1], tp[2], n[0], n[1], n[2], tx / (2f * s) + 0.5f, ty / (2f * s) + 0.5f, f.toFloat(), 1f)
            val sk = vNorm(floatArrayOf(
                u[0] * p[2] * lift + v[0] * p[3] * lift + n[0] * bevel,
                u[1] * p[2] * lift + v[1] * p[3] * lift + n[1] * bevel,
                u[2] * p[2] * lift + v[2] * p[3] * lift + n[2] * bevel
            ))
            skTop[i] = acc.vert(tp[0], tp[1], tp[2], sk[0], sk[1], sk[2], tx / (2f * s) + 0.5f, ty / (2f * s) + 0.5f, f.toFloat(), 0.95f)
            val bx = p[0] + cr * p[2]
            val by = p[1] + cr * p[3]
            val bp = place(bx, by, zBot)
            skBot[i] = acc.vert(bp[0], bp[1], bp[2], sk[0], sk[1], sk[2], bx / (2f * s) + 0.5f, by / (2f * s) + 0.5f, f.toFloat(), 0.8f)
        }
        for (i in 0 until m) {
            val j = (i + 1) % m
            acc.tri(centerIdx, top[i], top[j])
            acc.quad(skBot[i], skBot[j], skTop[j], skTop[i])
        }
    }

    // ------------------------------------------------------------------
    // Polytop konveks berbevel generik (inset + chamfer 3 baris + cap sudut)
    // ------------------------------------------------------------------
    private fun beveledPolytope(
        acc: Acc, verts: Array<FloatArray>, rawFaces: List<IntArray>,
        bevel: Float, dome: Float, rings: Int
    ) {
        val pc = vMean(verts.toList())
        val faces = ArrayList<IntArray>()
        val fn = ArrayList<FloatArray>()
        val fc = ArrayList<FloatArray>()
        for (rf in rawFaces) {
            var f = rf
            val cen = vMean(f.map { verts[it] })
            var nrm = newell(f.map { verts[it] })
            if (vDot(nrm, vSub(cen, pc)) < 0f) { f = f.reversedArray(); nrm = vMul(nrm, -1f) }
            faces.add(f); fn.add(vNorm(nrm)); fc.add(cen)
        }
        val nF = faces.size

        // titik inset tiap sisi
        val q = Array(nF) { fi ->
            val f = faces[fi]
            Array(f.size) { k ->
                val p = verts[f[k]]
                val dir = vSub(fc[fi], p)
                val l = vLen(dir)
                val t = if (l < 1e-6f) 0f else min(bevel / l, 0.45f)
                vAdd(p, vMul(dir, t))
            }
        }

        // permukaan atas tiap sisi (opsional cembung)
        for (fi in 0 until nF) {
            val n = fn[fi]
            val pts = q[fi]
            val m = pts.size
            val c2 = vMean(pts.toList())
            val e1 = vNorm(vSub(pts[0], c2))
            val e2 = vCross(n, e1)
            var size = 0.0001f
            for (p in pts) size = max(size, vLen(vSub(p, c2)))
            val slot = fi.toFloat()
            val cIdx = acc.vert(
                c2[0] + n[0] * dome, c2[1] + n[1] * dome, c2[2] + n[2] * dome,
                n[0], n[1], n[2], 0.5f, 0.5f, slot, 1f
            )
            val ringIdx = Array(rings) { IntArray(m) }
            for (j in 1..rings) {
                val t = j.toFloat() / rings
                for (i in 0 until m) {
                    val rel = vSub(pts[i], c2)
                    val rr = max(vLen(rel), 1e-5f)
                    val rd = vMul(rel, 1f / rr)
                    val bulge = dome * (1f - t * t)
                    val rp = vMul(rel, t)
                    val pos = vAdd(vAdd(c2, rp), vMul(n, bulge))
                    val nn = vNorm(vAdd(n, vMul(rd, 2f * dome * t / rr)))
                    ringIdx[j - 1][i] = acc.vert(
                        pos[0], pos[1], pos[2], nn[0], nn[1], nn[2],
                        vDot(rp, e1) / (2f * size) + 0.5f, vDot(rp, e2) / (2f * size) + 0.5f,
                        slot, 1f - 0.1f * t * t
                    )
                }
            }
            for (i in 0 until m) acc.tri(cIdx, ringIdx[0][i], ringIdx[0][(i + 1) % m])
            for (j in 0 until rings - 1) {
                for (i in 0 until m) {
                    acc.quad(ringIdx[j][i], ringIdx[j][(i + 1) % m], ringIdx[j + 1][(i + 1) % m], ringIdx[j + 1][i])
                }
            }
        }

        // strip chamfer antar sisi bertetangga
        val edgeMap = HashMap<Int, IntArray>()
        for (fi in 0 until nF) {
            val f = faces[fi]
            for (i in f.indices) edgeMap[f[i] * 1024 + f[(i + 1) % f.size]] = intArrayOf(fi, i)
        }
        for (fi in 0 until nF) {
            val f = faces[fi]
            val m = f.size
            for (i in 0 until m) {
                val a = f[i]; val b = f[(i + 1) % m]
                if (a > b) continue
                val tw = edgeMap[b * 1024 + a] ?: continue
                val gi = tw[0]; val j = tw[1]
                val g = faces[gi]
                val pA = q[fi][i]; val pB = q[fi][(i + 1) % m]
                val pC = q[gi][j]; val pD = q[gi][(j + 1) % g.size]
                val nf = fn[fi]; val ng = fn[gi]
                val nm = vNorm(vAdd(nf, ng))
                val push = 0.22f * bevel
                val pAm = vAdd(vMul(vAdd(pA, pD), 0.5f), vMul(nm, push))
                val pBm = vAdd(vMul(vAdd(pB, pC), 0.5f), vMul(nm, push))
                val nfSide = vNorm(vAdd(vMul(nf, 0.75f), vMul(ng, 0.25f)))
                val ngSide = vNorm(vAdd(vMul(ng, 0.75f), vMul(nf, 0.25f)))
                val iA = acc.vert(pA[0], pA[1], pA[2], nfSide[0], nfSide[1], nfSide[2], 0f, 0f, -1f, 0.75f)
                val iB = acc.vert(pB[0], pB[1], pB[2], nfSide[0], nfSide[1], nfSide[2], 0f, 1f, -1f, 0.75f)
                val iAm = acc.vert(pAm[0], pAm[1], pAm[2], nm[0], nm[1], nm[2], 0.5f, 0f, -1f, 0.42f)
                val iBm = acc.vert(pBm[0], pBm[1], pBm[2], nm[0], nm[1], nm[2], 0.5f, 1f, -1f, 0.42f)
                val iC = acc.vert(pC[0], pC[1], pC[2], ngSide[0], ngSide[1], ngSide[2], 1f, 1f, -1f, 0.75f)
                val iD = acc.vert(pD[0], pD[1], pD[2], ngSide[0], ngSide[1], ngSide[2], 1f, 0f, -1f, 0.75f)
                acc.quad(iA, iB, iBm, iAm)
                acc.quad(iAm, iBm, iC, iD)
            }
        }

        // cap sudut di tiap vertex polytop
        for (vi in verts.indices) {
            val ptsList = ArrayList<FloatArray>()
            val nrms = ArrayList<FloatArray>()
            for (fi in 0 until nF) {
                val f = faces[fi]
                for (k in f.indices) if (f[k] == vi) { ptsList.add(q[fi][k]); nrms.add(fn[fi]) }
            }
            if (ptsList.size < 3) continue
            var axis = floatArrayOf(0f, 0f, 0f)
            for (nn in nrms) axis = vAdd(axis, nn)
            axis = vNorm(axis)
            val ref = if (abs(axis[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
            val t1 = vNorm(vCross(axis, ref))
            val t2 = vCross(axis, t1)
            val cen = vMean(ptsList)
            val order = ptsList.indices.sortedBy {
                val rel = vSub(ptsList[it], cen)
                atan2(vDot(rel, t2), vDot(rel, t1))
            }
            val ci = acc.vert(cen[0], cen[1], cen[2], axis[0], axis[1], axis[2], 0.5f, 0.5f, -1f, 0.35f)
            val idxs = order.map { k ->
                val p = ptsList[k]
                val nn = vNorm(vAdd(vMul(nrms[k], 0.5f), vMul(axis, 0.5f)))
                acc.vert(p[0], p[1], p[2], nn[0], nn[1], nn[2], 0.5f, 0.5f, -1f, 0.45f)
            }
            for (k in idxs.indices) acc.tri(ci, idxs[k], idxs[(k + 1) % idxs.size])
        }
    }

    private fun buildWindmill(acc: Acc) {
        val vs = arrayOf(
            floatArrayOf(-0.5f, -0.5f, -0.5f), floatArrayOf(0.5f, -0.5f, -0.5f), floatArrayOf(-0.5f, 0.5f, -0.5f),
            floatArrayOf(-0.5f, -0.5f, 0.5f), floatArrayOf(0.5f, -0.5f, 0.5f), floatArrayOf(-0.5f, 0.5f, 0.5f)
        )
        val fs = listOf(
            intArrayOf(3, 4, 5), intArrayOf(0, 2, 1), intArrayOf(0, 1, 4, 3),
            intArrayOf(0, 3, 5, 2), intArrayOf(1, 2, 5, 4)
        )
        beveledPolytope(acc, vs, fs, 0.075f, 0f, 1)
    }

    private fun tetraVerts(s: Float) = arrayOf(
        floatArrayOf(s, s, s), floatArrayOf(s, -s, -s),
        floatArrayOf(-s, s, -s), floatArrayOf(-s, -s, s)
    )

    private fun tetraFaces() = listOf(
        intArrayOf(0, 1, 2), intArrayOf(0, 1, 3), intArrayOf(0, 2, 3), intArrayOf(1, 2, 3)
    )

    private fun buildTetra(acc: Acc) = beveledPolytope(acc, tetraVerts(0.55f), tetraFaces(), 0.08f, 0f, 1)

    private fun buildMorphix(acc: Acc) = beveledPolytope(acc, tetraVerts(0.54f), tetraFaces(), 0.06f, 0.13f, 3)

    private fun buildSkewb(acc: Acc) {
        val vs = arrayOf(
            floatArrayOf(0.7f, 0.5f, 0f), floatArrayOf(0f, 0.5f, 0.7f),
            floatArrayOf(-0.7f, 0.5f, 0f), floatArrayOf(0f, 0.5f, -0.7f),
            floatArrayOf(0.28f, -0.5f, 0f), floatArrayOf(0f, -0.5f, 0.28f),
            floatArrayOf(-0.28f, -0.5f, 0f), floatArrayOf(0f, -0.5f, -0.28f)
        )
        val fs = listOf(
            intArrayOf(0, 1, 2, 3),
            intArrayOf(0, 1, 5, 4), intArrayOf(1, 2, 6, 5),
            intArrayOf(2, 3, 7, 6), intArrayOf(3, 0, 4, 7),
            intArrayOf(4, 5, 6, 7)
        )
        beveledPolytope(acc, vs, fs, 0.06f, 0f, 1)
    }

    private fun buildDodeca(acc: Acc) {
        val vs = Array(10) { k ->
            val i = k % 5
            val ang = 2f * PIF * i / 5f + PIF / 2f
            val top = k < 5
            val rad = if (top) 0.62f else 0.40f
            floatArrayOf(rad * cos(ang), if (top) 0.3f else -0.3f, rad * sin(ang))
        }
        val fs = ArrayList<IntArray>()
        fs.add(intArrayOf(0, 1, 2, 3, 4))
        for (i in 0 until 5) fs.add(intArrayOf(i, (i + 1) % 5, 5 + (i + 1) % 5, 5 + i))
        fs.add(intArrayOf(5, 6, 7, 8, 9))
        beveledPolytope(acc, vs, fs, 0.05f, 0f, 1)
    }

    // ------------------------------------------------------------------
    // Inti mekanik: bola hitam doff + cincin emas & krom di pusat (0,0,0)
    // ------------------------------------------------------------------
    private fun buildInnerCore(acc: Acc) {
        val radius = 0.46f
        val nl = 24
        val nm = 36
        val base = acc.vertexCount
        for (i in 0..nl) {
            val th = PIF * i / nl
            for (j in 0..nm) {
                val ph = 2f * PIF * j / nm
                val nx = sin(th) * cos(ph); val ny = cos(th); val nz = sin(th) * sin(ph)
                acc.vert(nx * radius, ny * radius, nz * radius, nx, ny, nz,
                    j.toFloat() / nm, i.toFloat() / nl, SLOT_CORE, 1f)
            }
        }
        for (i in 0 until nl) {
            for (j in 0 until nm) {
                val a = base + i * (nm + 1) + j
                acc.quad(a, a + 1, a + nm + 2, a + nm + 1)
            }
        }
        addTorus(acc, 0.47f, 0.042f, 48, 14, SLOT_GOLD, false)
        addTorus(acc, 0.47f, 0.034f, 48, 14, SLOT_CHROME, true)
    }

    private fun addTorus(acc: Acc, major: Float, minor: Float, nMajor: Int, nMinor: Int, slot: Float, swap: Boolean) {
        val base = acc.vertexCount
        for (i in 0..nMajor) {
            val th = 2f * PIF * i / nMajor
            val ct = cos(th); val st = sin(th)
            for (j in 0..nMinor) {
                val ph = 2f * PIF * j / nMinor
                val cp = cos(ph); val sp = sin(ph)
                var px = (major + minor * cp) * ct
                var py = minor * sp
                var pz = (major + minor * cp) * st
                var nx = cp * ct; var ny = sp; var nz = cp * st
                if (swap) {
                    val tpy = py; py = -pz; pz = tpy
                    val tny = ny; ny = -nz; nz = tny
                }
                acc.vert(px, py, pz, nx, ny, nz, i.toFloat() / nMajor, j.toFloat() / nMinor, slot, 1f)
            }
        }
        for (i in 0 until nMajor) {
            for (j in 0 until nMinor) {
                val a = base + i * (nMinor + 1) + j
                acc.quad(a, a + nMinor + 1, a + nMinor + 2, a + 1)
            }
        }
    }
}
