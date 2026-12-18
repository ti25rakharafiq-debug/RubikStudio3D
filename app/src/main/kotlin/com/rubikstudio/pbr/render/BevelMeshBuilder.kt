package com.rubikstudio.pbr.render

import kotlin.math.PI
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

/** Rotasi vektor p dengan rotasi terpendek yang memetakan vektor satuan from ke vektor satuan to. */
private fun rotateFromTo(p: FloatArray, from: FloatArray, to: FloatArray): FloatArray {
    val a = vNorm(from)
    val b = vNorm(to)
    val d = vDot(a, b)
    if (d > 0.999999f) return p.copyOf()
    if (d < -0.999999f) {
        var ax = vCross(a, floatArrayOf(1f, 0f, 0f))
        if (vLen(ax) < 1e-4f) ax = vCross(a, floatArrayOf(0f, 1f, 0f))
        ax = vNorm(ax)
        // Rotasi 180 derajat terhadap ax: 2*(ax.p)*ax - p
        return vSub(vMul(ax, 2f * vDot(ax, p)), p)
    }
    val c = vCross(a, b)
    val s = sqrt((1f + d) * 2f)
    val invS = 1f / s
    val qx = c[0] * invS
    val qy = c[1] * invS
    val qz = c[2] * invS
    val qw = s * 0.5f
    val qv = floatArrayOf(qx, qy, qz)
    val t = vMul(vCross(qv, p), 2f)
    return vAdd(vAdd(p, vMul(t, qw)), vCross(qv, t))
}

/** Setengah-ruang n . x <= d */
private class HalfSpace(val n: FloatArray, val d: Float)

/** Pemecah polihedron konveks eksak dari perpotongan bidang setengah-ruang n_i . x <= d_i. */
private fun polyhedronFromPlanes(planes: List<HalfSpace>): Pair<Array<FloatArray>, List<IntArray>> {
    val m = planes.size
    val verts = ArrayList<FloatArray>()
    for (i in 0 until m) {
        val n1 = planes[i].n; val d1 = planes[i].d
        for (j in i + 1 until m) {
            val n2 = planes[j].n; val d2 = planes[j].d
            for (k in j + 1 until m) {
                val n3 = planes[k].n; val d3 = planes[k].d
                val n2xn3 = vCross(n2, n3)
                val det = vDot(n1, n2xn3)
                if (abs(det) < 1e-6f) continue
                val n3xn1 = vCross(n3, n1)
                val n1xn2 = vCross(n1, n2)
                val p = vMul(
                    vAdd(vAdd(vMul(n2xn3, d1), vMul(n3xn1, d2)), vMul(n1xn2, d3)),
                    1f / det
                )
                var inside = true
                for (q in 0 until m) {
                    if (vDot(planes[q].n, p) > planes[q].d + 1e-4f) {
                        inside = false
                        break
                    }
                }
                if (!inside) continue
                var dup = false
                for (ex in verts) {
                    if (vLen(vSub(ex, p)) < 1e-3f) {
                        dup = true
                        break
                    }
                }
                if (!dup) verts.add(p)
            }
        }
    }

    val faces = ArrayList<IntArray>()
    for (q in 0 until m) {
        val n = planes[q].n
        val d = planes[q].d
        val onPlane = ArrayList<Int>()
        for (vi in verts.indices) {
            if (abs(vDot(n, verts[vi]) - d) < 1.5e-3f) onPlane.add(vi)
        }
        if (onPlane.size < 3) continue
        val cen = vMean(onPlane.map { verts[it] })
        val ref = if (abs(n[1]) < 0.9f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val t1 = vNorm(vCross(n, ref))
        val t2 = vCross(n, t1)
        val sorted = onPlane.sortedBy { idx ->
            val rel = vSub(verts[idx], cen)
            atan2(vDot(rel, t2), vDot(rel, t1))
        }
        faces.add(sorted.toIntArray())
    }
    return Pair(verts.toTypedArray(), faces)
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

    /** Memproyeksikan keping kubus (hx, hy, hz) ke permukaan bola sejati radius R. */
    fun spherifyCubie(cx: Float, cy: Float, cz: Float, outerR: Float) {
        for (k in 0 until vc) {
            val o = k * S
            val wx = cx + vd[o]
            val wy = cy + vd[o + 1]
            val wz = cz + vd[o + 2]
            val maxAxis = maxOf(abs(wx), abs(wy), abs(wz))
            val len = max(sqrt(wx * wx + wy * wy + wz * wz), 1e-6f)
            // Skala radial mempertahankan selisih ketinggian panel stiker di kulit bola
            val radialScale = (outerR + (maxAxis - 1.5f) * 0.55f) / len
            val sx = wx * radialScale
            val sy = wy * radialScale
            val sz = wz * radialScale
            vd[o] = sx - cx
            vd[o + 1] = sy - cy
            vd[o + 2] = sz - cz
            // Campurkan normal bola halus agar refleksi mengilap seperti bola kaca/keramik
            val nx = sx / max(outerR, 1e-4f)
            val ny = sy / max(outerR, 1e-4f)
            val nz = sz / max(outerR, 1e-4f)
            val slot = vd[o + 8]
            val blend = if (slot >= 0f) 0.88f else 0.45f
            val bnx = vd[o + 3] * (1f - blend) + nx * blend
            val bny = vd[o + 4] * (1f - blend) + ny * blend
            val bnz = vd[o + 5] * (1f - blend) + nz * blend
            val nl = max(sqrt(bnx * bnx + bny * bny + bnz * bnz), 1e-6f)
            vd[o + 3] = bnx / nl
            vd[o + 4] = bny / nl
            vd[o + 5] = bnz / nl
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
        "CUBE_BEVEL", "WINDMILL_WEDGE", "WINDMILL_CORNER", "WINDMILL_EDGE", "WINDMILL_CENTER",
        "SPHERE_PATCH", "TETRA_PIECE", "PYRA_TIP", "PYRA_AXIAL", "PYRA_EDGE",
        "MORPHIX_PIECE", "MORPHIX_CORNER", "MORPHIX_EDGE", "MORPHIX_CENTER",
        "SKEWB_PIECE", "SKEWB_CORNER", "SKEWB_CENTER",
        "DODECA_PIECE", "DODECA_CORNER", "DODECA_EDGE", "DODECA_CENTER",
        KEY_INNER_CORE
    )

    fun build(meshKey: String): MeshData {
        val acc = Acc()
        var snap = false
        when {
            meshKey == "CUBE_BEVEL" -> { buildCubeBevel(acc, 0.11f); snap = true }
            meshKey.startsWith("BOX_BEVEL_") -> {
                snap = true
                val dims = meshKey.removePrefix("BOX_BEVEL_").split("_").mapNotNull { it.toIntOrNull() }
                if (dims.size == 3) {
                    buildBoxBevel(
                        acc,
                        max(dims[0] / 200f, MIN_BOX_HALF),
                        max(dims[1] / 200f, MIN_BOX_HALF),
                        max(dims[2] / 200f, MIN_BOX_HALF),
                        0.068f
                    )
                } else {
                    buildCubeBevel(acc, 0.068f)
                }
            }
            meshKey == "SPHERE_PATCH" -> { buildSpherePatch(acc); snap = false }
            meshKey.startsWith("SPHERE_PATCH_") -> {
                buildCubeBevel(acc, 0.085f)
                snap = false
                val idx = meshKey.removePrefix("SPHERE_PATCH_").split("_").map { it.toInt() }
                acc.spherifyCubie(idx[0] - 1f, idx[1] - 1f, idx[2] - 1f, 1.54f)
            }
            meshKey == "WINDMILL_CORNER" -> buildWindmillCorner(acc)
            meshKey == "WINDMILL_EDGE" -> buildWindmillEdge(acc)
            meshKey == "WINDMILL_CENTER" -> buildWindmillCenter(acc)
            meshKey == "WINDMILL_WEDGE" -> buildWindmillCorner(acc)
            meshKey == "PYRA_TIP" -> buildPyraminxPiece(acc, 0)
            meshKey == "PYRA_AXIAL" -> buildPyraminxPiece(acc, 1)
            meshKey == "PYRA_EDGE" || meshKey == "TETRA_PIECE" -> buildPyraminxPiece(acc, 2)
            meshKey == "MORPHIX_CORNER" -> buildMorphixPiece(acc, 0)
            meshKey == "MORPHIX_EDGE" || meshKey == "MORPHIX_PIECE" -> buildMorphixPiece(acc, 1)
            meshKey == "MORPHIX_CENTER" -> buildMorphixPiece(acc, 2)
            meshKey == "SKEWB_CENTER" -> buildSkewbPiece(acc, isCenter = true)
            meshKey == "SKEWB_CORNER" || meshKey == "SKEWB_PIECE" -> buildSkewbPiece(acc, isCenter = false)
            meshKey == "DODECA_CENTER" -> buildMegaminxPiece(acc, 0)
            meshKey == "DODECA_EDGE" || meshKey == "DODECA_PIECE" -> buildMegaminxPiece(acc, 1)
            meshKey == "DODECA_CORNER" -> buildMegaminxPiece(acc, 2)
            meshKey == KEY_INNER_CORE -> buildInnerCore(acc)
            else -> { buildCubeBevel(acc, 0.11f); snap = true }
        }
        return acc.finish(snap)
    }

    // ------------------------------------------------------------------
    // Kubus berbevel: bodi rounded-box + 6 panel stiker timbul
    // ------------------------------------------------------------------
    private const val MIN_BOX_HALF = 0.025f

    private fun buildCubeBevel(acc: Acc, bevelRadius: Float) {
        for (f in 0 until 6) {
            roundedFace(acc, f, 0.5f, bevelRadius, 4, 1, 0f, -1f)
            stickerPlate(acc, f, 0.5f, 0.375f, 0.072f, 0.018f, 0.016f, 5)
        }
    }

    /**
     * Balok berbevel dengan setengah-ukuran (hx, hy, hz) sebenarnya. Radius bevel, ukuran panel stiker,
     * radius sudut & bibir stiker semuanya dihitung proporsional terhadap ketebalan tiap sumbu,
     * sehingga sudut panel selalu positif (tidak terlipat/inverted) walau lapisan sangat tipis.
     */
    private fun buildBoxBevel(acc: Acc, hx: Float, hy: Float, hz: Float, bevelRadius: Float) {
        val half = floatArrayOf(hx, hy, hz)
        val r = min(bevelRadius, 0.45f * min(hx, min(hy, hz)))
        for (f in 0 until 6) {
            roundedFaceBox(acc, f, half, r, 4, 1, 0f, -1f)
            stickerPlateBox(acc, f, half, r, 0.75f, 0.072f, 0.018f, 0.016f, 5)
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

    /** Setengah-ukuran sisi: [hn, hu, hv] = sepanjang normal, sumbu U, sumbu V. */
    private fun faceExtent(f: Int, half: FloatArray): FloatArray {
        val n = FACE_N[f]; val u = FACE_U[f]; val v = FACE_V[f]
        return floatArrayOf(
            abs(n[0]) * half[0] + abs(n[1]) * half[1] + abs(n[2]) * half[2],
            abs(u[0]) * half[0] + abs(u[1]) * half[1] + abs(u[2]) * half[2],
            abs(v[0]) * half[0] + abs(v[1]) * half[1] + abs(v[2]) * half[2]
        )
    }

    private fun roundedFace(
        acc: Acc, f: Int, h: Float, r: Float, seg: Int, flatDiv: Int,
        dome: Float, centerSlot: Float
    ) = roundedFaceBox(acc, f, floatArrayOf(h, h, h), r, seg, flatDiv, dome, centerSlot)

    private fun roundedFaceBox(
        acc: Acc, f: Int, half: FloatArray, r: Float, seg: Int, flatDiv: Int,
        dome: Float, centerSlot: Float
    ) {
        val n = FACE_N[f]; val u = FACE_U[f]; val v = FACE_V[f]
        val ext = faceExtent(f, half)
        val hn = ext[0]; val hu = ext[1]; val hv = ext[2]
        val inX = max(half[0] - r, 1e-4f)
        val inY = max(half[1] - r, 1e-4f)
        val inZ = max(half[2] - r, 1e-4f)
        val innerU = max(hu - r, 1e-4f)
        val innerV = max(hv - r, 1e-4f)
        val linesU = gridLines(hu, r, seg, flatDiv)
        val linesV = gridLines(hv, r, seg, flatDiv)
        val cu = linesU.size
        val cv = linesV.size
        val passes = if (centerSlot < 0f) 1 else 2
        for (pass in 0 until passes) {
            val slot = if (pass == 0) -1f else centerSlot
            val base = acc.vertexCount
            for (j in 0 until cv) {
                for (i in 0 until cu) {
                    val a = linesU[i]; val b = linesV[j]
                    val px = n[0] * hn + u[0] * a + v[0] * b
                    val py = n[1] * hn + u[1] * a + v[1] * b
                    val pz = n[2] * hn + u[2] * a + v[2] * b
                    val ix = px.coerceIn(-inX, inX)
                    val iy = py.coerceIn(-inY, inY)
                    val iz = pz.coerceIn(-inZ, inZ)
                    var dx = px - ix; var dy = py - iy; var dz = pz - iz
                    val dl = max(sqrt(dx * dx + dy * dy + dz * dz), 1e-6f)
                    dx /= dl; dy /= dl; dz /= dl
                    var posx = ix + dx * r
                    var posy = iy + dy * r
                    var posz = iz + dz * r
                    var fnx = dx; var fny = dy; var fnz = dz
                    if (dome > 0f) {
                        val uu = a.coerceIn(-innerU, innerU) / innerU
                        val vv = b.coerceIn(-innerV, innerV) / innerV
                        val bulge = dome * (1f - uu * uu) * (1f - vv * vv)
                        posx += dx * bulge; posy += dy * bulge; posz += dz * bulge
                        val inFlat = abs(a) <= innerU + 1e-5f && abs(b) <= innerV + 1e-5f
                        if (inFlat) {
                            val dBu = -2f * dome * uu / innerU * (1f - vv * vv)
                            val dBv = -2f * dome * vv / innerV * (1f - uu * uu)
                            val tx = dx - u[0] * dBu - v[0] * dBv
                            val ty = dy - u[1] * dBu - v[1] * dBv
                            val tz = dz - u[2] * dBu - v[2] * dBv
                            val tl = max(sqrt(tx * tx + ty * ty + tz * tz), 1e-6f)
                            fnx = tx / tl; fny = ty / tl; fnz = tz / tl
                        }
                    }
                    val eu = max(abs(a) - innerU, 0f) / r
                    val ev = max(abs(b) - innerV, 0f) / r
                    val e = min(max(eu, ev), 1f)
                    val ao = 1f - 0.62f * e.pow(1.6f)
                    acc.vert(posx, posy, posz, fnx, fny, fnz, a / (2f * hu) + 0.5f, b / (2f * hv) + 0.5f, slot, ao)
                }
            }
            for (j in 0 until cv - 1) {
                for (i in 0 until cu - 1) {
                    val central = i >= seg && i < seg + flatDiv && j >= seg && j < seg + flatDiv
                    val draw = if (passes == 1) true else if (pass == 0) !central else central
                    if (!draw) continue
                    val q = base + j * cu + i
                    acc.quad(q, q + 1, q + 1 + cu, q + cu)
                }
            }
        }
    }

    private fun stickerPlate(
        acc: Acc, f: Int, h: Float, s: Float, cr: Float,
        lift: Float, bevel: Float, cornerSeg: Int
    ) = stickerPlateBox(acc, f, floatArrayOf(h, h, h), 0f, s / h, cr, lift, bevel, cornerSeg)

    /**
     * Panel stiker/kaca timbul tipis berpinggir miring, sudut membulat. Ukuran panel = sFrac x setengah-sisi
     * (dibatasi agar tetap di area datar bodi), radius sudut & bevel dibatasi proporsional terhadap panel,
     * sehingga semua titik sudut berada pada sisi tandanya sendiri (tidak ada lipatan) pada layer tertipis.
     */
    private fun stickerPlateBox(
        acc: Acc, f: Int, half: FloatArray, bodyR: Float, sFrac: Float, crMax: Float,
        liftMax: Float, bevelMax: Float, cornerSeg: Int
    ) {
        val n = FACE_N[f]; val u = FACE_U[f]; val v = FACE_V[f]
        val ext = faceExtent(f, half)
        val hn = ext[0]; val hu = ext[1]; val hv = ext[2]
        val sa = max(min(hu * sFrac, 0.97f * (hu - bodyR)), 0.004f)
        val sb = max(min(hv * sFrac, 0.97f * (hv - bodyR)), 0.004f)
        val cr = min(crMax, 0.45f * min(sa, sb))
        val lift = liftMax
        val bevel = min(bevelMax, 0.5f * cr)
        val signs = arrayOf(
            floatArrayOf(1f, 1f), floatArrayOf(-1f, 1f),
            floatArrayOf(-1f, -1f), floatArrayOf(1f, -1f)
        )
        val pts = ArrayList<FloatArray>()
        for (c in 0 until 4) {
            val ccx = signs[c][0] * (sa - cr)
            val ccy = signs[c][1] * (sb - cr)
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
        val zTop = hn + lift
        val zBot = hn - 0.003f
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
            top[i] = acc.vert(tp[0], tp[1], tp[2], n[0], n[1], n[2], tx / (2f * sa) + 0.5f, ty / (2f * sb) + 0.5f, f.toFloat(), 1f)
            val sk = vNorm(floatArrayOf(
                u[0] * p[2] * lift + v[0] * p[3] * lift + n[0] * bevel,
                u[1] * p[2] * lift + v[1] * p[3] * lift + n[1] * bevel,
                u[2] * p[2] * lift + v[2] * p[3] * lift + n[2] * bevel
            ))
            skTop[i] = acc.vert(tp[0], tp[1], tp[2], sk[0], sk[1], sk[2], tx / (2f * sa) + 0.5f, ty / (2f * sb) + 0.5f, f.toFloat(), 0.95f)
            val bx = p[0] + cr * p[2]
            val by = p[1] + cr * p[3]
            val bp = place(bx, by, zBot)
            skBot[i] = acc.vert(bp[0], bp[1], bp[2], sk[0], sk[1], sk[2], bx / (2f * sa) + 0.5f, by / (2f * sb) + 0.5f, f.toFloat(), 0.8f)
        }
        for (i in 0 until m) {
            val j = (i + 1) % m
            acc.tri(centerIdx, top[i], top[j])
            acc.quad(skBot[i], skBot[j], skTop[j], skTop[i])
        }
    }

    // ------------------------------------------------------------------
    // Polytop konveks berbevel dengan pemetaan slot per normal sisi
    // ------------------------------------------------------------------
    private fun beveledPolytope(
        acc: Acc,
        verts: Array<FloatArray>,
        rawFaces: List<IntArray>,
        bevel: Float,
        dome: Float,
        rings: Int,
        slotResolver: (FloatArray) -> Float
    ) {
        if (verts.isEmpty() || rawFaces.isEmpty()) return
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

        val q = Array(nF) { fi ->
            val f = faces[fi]
            Array(f.size) { k ->
                val p = verts[f[k]]
                val dir = vSub(fc[fi], p)
                val l = vLen(dir)
                val t = if (l < 1e-6f) 0f else min(bevel / l, 0.42f)
                vAdd(p, vMul(dir, t))
            }
        }

        for (fi in 0 until nF) {
            val n = fn[fi]
            val pts = q[fi]
            val m = pts.size
            val c2 = vMean(pts.toList())
            val e1 = vNorm(vSub(pts[0], c2))
            val e2 = vCross(n, e1)
            var size = 0.0001f
            for (p in pts) size = max(size, vLen(vSub(p, c2)))
            val slot = slotResolver(n)
            val faceDome = if (slot >= 0f) dome else 0f
            val faceRings = if (slot >= 0f) rings else 1
            val cIdx = acc.vert(
                c2[0] + n[0] * faceDome, c2[1] + n[1] * faceDome, c2[2] + n[2] * faceDome,
                n[0], n[1], n[2], 0.5f, 0.5f, slot, 1f
            )
            val ringIdx = Array(faceRings) { IntArray(m) }
            for (j in 1..faceRings) {
                val t = j.toFloat() / faceRings
                for (i in 0 until m) {
                    val rel = vSub(pts[i], c2)
                    val rr = max(vLen(rel), 1e-5f)
                    val rd = vMul(rel, 1f / rr)
                    val bulge = faceDome * (1f - t * t)
                    val rp = vMul(rel, t)
                    val pos = vAdd(vAdd(c2, rp), vMul(n, bulge))
                    val nn = vNorm(vAdd(n, vMul(rd, 2f * faceDome * t / rr)))
                    ringIdx[j - 1][i] = acc.vert(
                        pos[0], pos[1], pos[2], nn[0], nn[1], nn[2],
                        vDot(rp, e1) / (2f * size) + 0.5f, vDot(rp, e2) / (2f * size) + 0.5f,
                        slot, 1f - 0.1f * t * t
                    )
                }
            }
            for (i in 0 until m) acc.tri(cIdx, ringIdx[0][i], ringIdx[0][(i + 1) % m])
            for (j in 0 until faceRings - 1) {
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

    /** Memetakan normal wajah keping ke daftar normal lokal stiker (0..k-1) atau SLOT_BODY (-1). */
    private fun matchStickerSlot(faceNormal: FloatArray, targetNormals: List<FloatArray>): Float {
        var bestIdx = -1
        var bestDot = 0.65f
        for (i in targetNormals.indices) {
            val d = vDot(faceNormal, targetNormals[i])
            if (d > bestDot) {
                bestDot = d
                bestIdx = i
            }
        }
        return if (bestIdx >= 0) bestIdx.toFloat() else SLOT_BODY
    }

    // ------------------------------------------------------------------
    // Windmill 3x3: irisan diagonal 45° (Corner prisma segitiga, Edge trapesium asimetris, Center belah ketupat)
    // ------------------------------------------------------------------
    private fun cubeSlotByNormal(n: FloatArray): Float {
        // Sisi miring 45° (+X + +Z) mendapat warna +X atau +Z sesuai orientasi luar
        val ax = abs(n[0]); val ay = abs(n[1]); val az = abs(n[2])
        if (ay > 0.85f) return if (n[1] > 0f) 2f else 3f
        // Pada bidang XZ, proyeksikan ke normal kubus dominan (untuk diagonal 45° (+X,+Z) -> +X=0)
        return if (ax >= az) {
            if (n[0] >= 0f) 0f else 1f
        } else {
            if (n[2] >= 0f) 4f else 5f
        }
    }

    private fun buildWindmillCorner(acc: Acc) {
        // Prisma segitiga sudut: sisi -X (-0.5), sisi +Z (+0.5), bidang potong diagonal 45° (x - z = 0)
        val vs = arrayOf(
            floatArrayOf(-0.5f, -0.5f, -0.5f), floatArrayOf(0.5f, -0.5f, 0.5f), floatArrayOf(-0.5f, -0.5f, 0.5f),
            floatArrayOf(-0.5f, 0.5f, -0.5f), floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(-0.5f, 0.5f, 0.5f)
        )
        val fs = listOf(
            intArrayOf(3, 5, 4), intArrayOf(0, 1, 2),
            intArrayOf(0, 2, 5, 3), intArrayOf(2, 1, 4, 5), intArrayOf(1, 0, 3, 4)
        )
        beveledPolytope(acc, vs, fs, 0.068f, 0f, 1) { n -> cubeSlotByNormal(n) }
    }

    private fun buildWindmillEdge(acc: Acc) {
        // Prisma trapesium asimetris untuk tepi Windmill (memberikan efek shape-shifting nyata)
        val vs = arrayOf(
            floatArrayOf(-0.5f, -0.5f, -0.22f), floatArrayOf(0.5f, -0.5f, -0.5f),
            floatArrayOf(0.5f, -0.5f, 0.5f), floatArrayOf(-0.5f, -0.5f, 0.5f),
            floatArrayOf(-0.5f, 0.5f, -0.22f), floatArrayOf(0.5f, 0.5f, -0.5f),
            floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(-0.5f, 0.5f, 0.5f)
        )
        val fs = listOf(
            intArrayOf(4, 7, 6, 5), intArrayOf(0, 1, 2, 3),
            intArrayOf(0, 3, 7, 4), intArrayOf(1, 5, 6, 2),
            intArrayOf(3, 2, 6, 7), intArrayOf(0, 4, 5, 1)
        )
        beveledPolytope(acc, vs, fs, 0.065f, 0f, 1) { n -> cubeSlotByNormal(n) }
    }

    private fun buildWindmillCenter(acc: Acc) {
        // Pusat lapisan tengah diputar 45° terhadap sumbu Y
        val d = 0.66f
        val vs = arrayOf(
            floatArrayOf(d, -0.5f, 0f), floatArrayOf(0f, -0.5f, d),
            floatArrayOf(-d, -0.5f, 0f), floatArrayOf(0f, -0.5f, -d),
            floatArrayOf(d, 0.5f, 0f), floatArrayOf(0f, 0.5f, d),
            floatArrayOf(-d, 0.5f, 0f), floatArrayOf(0f, 0.5f, -d)
        )
        val fs = listOf(
            intArrayOf(4, 5, 6, 7), intArrayOf(0, 3, 2, 1),
            intArrayOf(0, 1, 5, 4), intArrayOf(1, 2, 6, 5),
            intArrayOf(2, 3, 7, 6), intArrayOf(3, 0, 4, 7)
        )
        beveledPolytope(acc, vs, fs, 0.065f, 0f, 1) { n -> cubeSlotByNormal(n) }
    }

    // ------------------------------------------------------------------
    // Pyraminx: Tip (kind 0), Axial Center (kind 1), Edge (kind 2) -CAD Eksak
    // ------------------------------------------------------------------
    private fun tetraAxes(): Array<FloatArray> {
        val k = 1f / sqrt(3f)
        return arrayOf(
            floatArrayOf(k, k, k),
            floatArrayOf(k, -k, -k),
            floatArrayOf(-k, k, -k),
            floatArrayOf(-k, -k, k)
        )
    }

    private fun buildPolyPieceFromWorldPlanes(
        acc: Acc,
        planes: List<HalfSpace>,
        homePos: FloatArray,
        stickerWorldNormals: List<FloatArray>,
        bevel: Float,
        dome: Float,
        rings: Int
    ) {
        val (worldVerts, faces) = polyhedronFromPlanes(planes)
        val up = floatArrayOf(0f, 1f, 0f)
        val dir = vNorm(homePos)
        // Transformasikan vertex dunia ke bingkai lokal keping (homePos -> (0,0,0), dir -> +Y)
        val localVerts = Array(worldVerts.size) { i ->
            rotateFromTo(vSub(worldVerts[i], homePos), dir, up)
        }
        val localStickers = stickerWorldNormals.map { wn -> rotateFromTo(wn, dir, up) }
        beveledPolytope(acc, localVerts, faces, bevel, dome, rings) { fn ->
            matchStickerSlot(fn, localStickers)
        }
    }

    private fun buildPyraminxPiece(acc: Acc, kind: Int) {
        val u = tetraAxes()
        val faceN = Array(4) { vMul(u[it], -1f) }
        val planes = ArrayList<HalfSpace>()
        // 4 bidang sisi luar tetrahedron: dot(p, -u_i) <= 1/3
        for (i in 0 until 4) planes.add(HalfSpace(faceN[i], 1f / 3f))

        when (kind) {
            0 -> {
                // Tip 0: dot(p, u_0) >= 5/9 -> dot(p, -u_0) <= -5/9
                planes.add(HalfSpace(vMul(u[0], -1f), -5f / 9f))
                val homePos = vMul(u[0], 2f / 3f)
                val stickers = listOf(faceN[1], faceN[2], faceN[3])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.032f, 0f, 1)
            }
            1 -> {
                // Axial Center 0: 1/9 <= dot(p, u_0) <= 5/9 dan dot(p, u_j) <= 1/9 untuk j != 0
                planes.add(HalfSpace(u[0], 5f / 9f))
                planes.add(HalfSpace(vMul(u[0], -1f), -1f / 9f))
                for (j in 1..3) planes.add(HalfSpace(u[j], 1f / 9f))
                val homePos = vMul(u[0], 0.40f)
                val stickers = listOf(faceN[1], faceN[2], faceN[3])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.028f, 0f, 1)
            }
            else -> {
                // Edge (0, 1): dot(p, u_0) >= 1/9, dot(p, u_1) >= 1/9, dot(p, u_2) <= 1/9, dot(p, u_3) <= 1/9
                planes.add(HalfSpace(vMul(u[0], -1f), -1f / 9f))
                planes.add(HalfSpace(vMul(u[1], -1f), -1f / 9f))
                planes.add(HalfSpace(u[2], 1f / 9f))
                planes.add(HalfSpace(u[3], 1f / 9f))
                val homePos = vMul(vAdd(u[0], u[1]), 0.5f)
                val stickers = listOf(faceN[2], faceN[3])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.028f, 0f, 1)
            }
        }
    }

    // ------------------------------------------------------------------
    // Mastermorphix: Corner (kind 0), Edge (kind 1), Center (kind 2) - Cembung
    // 4 bidang potong u_i . p = 0 (sama dengan MoveDef cut 0.0 di PolyhedralPuzzleEngine) membagi tetrahedron
    // menjadi 14 sel komplementer tanpa tumpang tindih: 4 corner (+,-,-,-), 6 edge (+,+,-,-), 4 center (-,+,+,+).
    // Tiap keping mundur MORPH_CUT_GAP dari bidang potong sehingga ada celah chamfer kecil (nol overlap/z-fight).
    // ------------------------------------------------------------------
    private const val MORPH_CUT_GAP = 0.006f

    private fun buildMorphixPiece(acc: Acc, kind: Int) {
        val u = tetraAxes()
        val faceN = Array(4) { vMul(u[it], -1f) }
        val planes = ArrayList<HalfSpace>()
        for (i in 0 until 4) planes.add(HalfSpace(faceN[i], 1f / 3f))
        val g = MORPH_CUT_GAP

        when (kind) {
            0 -> {
                // Corner 0: u_0 >= 0 dan u_j <= 0 (j = 1..3); u_0 >= 3g sudah tersirat karena sum(u_i) = 0
                for (j in 1..3) planes.add(HalfSpace(u[j], -g))
                val homePos = vMul(u[0], 0.75f)
                val stickers = listOf(faceN[1], faceN[2], faceN[3])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.032f, 0.055f, 3)
            }
            1 -> {
                // Edge (0, 1): u_0 >= 0, u_1 >= 0, u_2 <= 0, u_3 <= 0
                planes.add(HalfSpace(vMul(u[0], -1f), -g))
                planes.add(HalfSpace(vMul(u[1], -1f), -g))
                planes.add(HalfSpace(u[2], -g))
                planes.add(HalfSpace(u[3], -g))
                val homePos = vMul(vAdd(u[0], u[1]), 0.5f)
                val stickers = listOf(faceN[2], faceN[3])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.030f, 0.055f, 3)
            }
            else -> {
                // Face Center pada sisi 0 (normal -u_0): u_0 <= 0 dan u_j >= 0 (j = 1..3)
                for (j in 1..3) planes.add(HalfSpace(vMul(u[j], -1f), -g))
                val homePos = vMul(faceN[0], 1f / 3f)
                val stickers = listOf(faceN[0])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.030f, 0.065f, 3)
            }
        }
    }

    // ------------------------------------------------------------------
    // Skewb: Center (piramida berlian) & Corner (tetrahedron siku-siku)
    // ------------------------------------------------------------------
    private fun buildSkewbPiece(acc: Acc, isCenter: Boolean) {
        val k = 1f / sqrt(3f)
        val diagAxes = arrayOf(
            floatArrayOf(k, k, k),
            floatArrayOf(-k, -k, k),
            floatArrayOf(k, -k, -k),
            floatArrayOf(-k, k, -k)
        )
        val planes = ArrayList<HalfSpace>()
        // 6 sisi kubus unit [-1, 1]^3
        for (f in 0 until 6) planes.add(HalfSpace(FACE_N[f], 1f))

        if (isCenter) {
            // Center +Y (face 2): dibatasi oleh 4 bidang potong diagonal melewati asal (dot <= 0)
            for (ax in diagAxes) planes.add(HalfSpace(ax, 0f))
            val homePos = floatArrayOf(0f, 1f, 0f)
            val stickers = listOf(FACE_N[2]) // +Y
            buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.055f, 0f, 1)
        } else {
            // Corner (+1, +1, +1): dibatasi oleh bidang potong diagonal dot(p, (k,k,k)) >= 0
            planes.add(HalfSpace(vMul(diagAxes[0], -1f), 0f))
            val homePos = floatArrayOf(1f, 1f, 1f)
            val stickers = listOf(FACE_N[0], FACE_N[2], FACE_N[4]) // +X, +Y, +Z
            buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.055f, 0f, 1)
        }
    }

    // ------------------------------------------------------------------
    // Megaminx: Center (kind 0), Edge (kind 1), Corner (kind 2) - Dodecahedron Eksak
    // ------------------------------------------------------------------
    private fun dodecaNormals(): Array<FloatArray> {
        val s = 2f / sqrt(5f)
        val c = 1f / sqrt(5f)
        val normals = Array(12) { floatArrayOf(0f, 0f, 0f) }
        normals[0] = floatArrayOf(0f, 1f, 0f)
        for (j in 0 until 5) {
            val th = (72.0 * j) * PI / 180.0
            normals[1 + j] = floatArrayOf(s * sin(th).toFloat(), c, s * cos(th).toFloat())
        }
        normals[6] = floatArrayOf(0f, -1f, 0f)
        for (j in 0 until 5) {
            val th = (36.0 + 72.0 * j) * PI / 180.0
            normals[7 + j] = floatArrayOf(s * sin(th).toFloat(), -c, s * cos(th).toFloat())
        }
        return normals
    }

    private fun buildMegaminxPiece(acc: Acc, kind: Int) {
        val normals = dodecaNormals()
        val c = 1f / sqrt(5f)
        val cutD = 0.68f
        val planes = ArrayList<HalfSpace>()
        // 12 bidang luar dodecahedron berjari-jari dalam 1.0
        for (f in 0 until 12) planes.add(HalfSpace(normals[f], 1f))

        when (kind) {
            0 -> {
                // Center 0 (+Y): berada di sisi dalam potongan 5 sisi tetangga (1..5), serta atas bidang potong 0
                planes.add(HalfSpace(vMul(normals[0], -1f), -cutD))
                for (j in 1..5) planes.add(HalfSpace(normals[j], cutD))
                val homePos = normals[0]
                val stickers = listOf(normals[0])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.036f, 0f, 1)
            }
            1 -> {
                // Edge (0, 1): berada di atas bidang potong 0 dan 1, serta di dalam tetangga lainnya
                planes.add(HalfSpace(vMul(normals[0], -1f), -cutD))
                planes.add(HalfSpace(vMul(normals[1], -1f), -cutD))
                for (f in 2 until 12) planes.add(HalfSpace(normals[f], cutD))
                val homePos = vMul(vAdd(normals[0], normals[1]), 1f / (1f + c))
                val stickers = listOf(normals[0], normals[1])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.034f, 0f, 1)
            }
            else -> {
                // Corner (0, 1, 2): berada di atas bidang potong 0, 1, 2, serta di dalam 9 sisi sisanya
                planes.add(HalfSpace(vMul(normals[0], -1f), -cutD))
                planes.add(HalfSpace(vMul(normals[1], -1f), -cutD))
                planes.add(HalfSpace(vMul(normals[2], -1f), -cutD))
                for (f in 3 until 12) planes.add(HalfSpace(normals[f], cutD))
                val homePos = vMul(vAdd(vAdd(normals[0], normals[1]), normals[2]), 1f / (1f + 2f * c))
                val stickers = listOf(normals[0], normals[1], normals[2])
                buildPolyPieceFromWorldPlanes(acc, planes, homePos, stickers, 0.032f, 0f, 1)
            }
        }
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
