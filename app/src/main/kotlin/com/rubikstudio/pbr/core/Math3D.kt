package com.rubikstudio.pbr.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Konstanta & utilitas skalar umum. */
object MathUtil {
    const val PI_F: Float = 3.14159265358979f
    const val TWO_PI_F: Float = 6.28318530717959f
    const val HALF_PI_F: Float = 1.57079632679490f
    const val DEG2RAD: Float = 0.01745329251994f
    const val RAD2DEG: Float = 57.2957795130823f
    const val EPSILON: Float = 1e-6f

    fun clamp(v: Float, lo: Float, hi: Float): Float = max(lo, min(hi, v))

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smoothStep(t: Float): Float {
        val c = clamp(t, 0f, 1f)
        return c * c * (3f - 2f * c)
    }

    fun easeInOutCubic(t: Float): Float {
        val c = clamp(t, 0f, 1f)
        return if (c < 0.5f) 4f * c * c * c else {
            val f = -2f * c + 2f
            1f - f * f * f / 2f
        }
    }
}

/** Vektor 3D immutable. */
data class Vec3(val x: Float, val y: Float, val z: Float) {

    operator fun plus(o: Vec3): Vec3 = Vec3(x + o.x, y + o.y, z + o.z)

    operator fun minus(o: Vec3): Vec3 = Vec3(x - o.x, y - o.y, z - o.z)

    operator fun times(s: Float): Vec3 = Vec3(x * s, y * s, z * s)

    operator fun times(o: Vec3): Vec3 = Vec3(x * o.x, y * o.y, z * o.z)

    operator fun div(s: Float): Vec3 = Vec3(x / s, y / s, z / s)

    operator fun unaryMinus(): Vec3 = Vec3(-x, -y, -z)

    infix fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z

    infix fun cross(o: Vec3): Vec3 = Vec3(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )

    fun lengthSquared(): Float = x * x + y * y + z * z

    fun length(): Float = sqrt(lengthSquared())

    fun normalized(): Vec3 {
        val len = length()
        return if (len < MathUtil.EPSILON) ZERO else Vec3(x / len, y / len, z / len)
    }

    fun distanceTo(o: Vec3): Float = (this - o).length()

    /** Rotasi Rodrigues di sekitar [axis] (tidak perlu ternormalisasi) sebesar [angleRad]. */
    fun rotateAroundAxis(axis: Vec3, angleRad: Float): Vec3 {
        val k = axis.normalized()
        if (k.lengthSquared() < MathUtil.EPSILON) return this
        val c = cos(angleRad)
        val s = sin(angleRad)
        return this * c + (k cross this) * s + k * ((k dot this) * (1f - c))
    }

    fun lerp(to: Vec3, t: Float): Vec3 = Vec3(
        x + (to.x - x) * t,
        y + (to.y - y) * t,
        z + (to.z - z) * t
    )

    fun toFloatArray(): FloatArray = floatArrayOf(x, y, z)

    fun approxEquals(o: Vec3, eps: Float = 1e-4f): Boolean =
        abs(x - o.x) <= eps && abs(y - o.y) <= eps && abs(z - o.z) <= eps

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val ONE = Vec3(1f, 1f, 1f)
        val UNIT_X = Vec3(1f, 0f, 0f)
        val UNIT_Y = Vec3(0f, 1f, 0f)
        val UNIT_Z = Vec3(0f, 0f, 1f)
    }
}

operator fun Float.times(v: Vec3): Vec3 = Vec3(v.x * this, v.y * this, v.z * this)

/** Quaternion rotasi (x, y, z, w) dengan w sebagai komponen skalar. */
data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {

    /** Hamilton product: hasil = this * other (rotasi [other] diterapkan lebih dulu). */
    operator fun times(other: Quat): Quat = Quat(
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w,
        w * other.w - x * other.x - y * other.y - z * other.z
    )

    fun conjugate(): Quat = Quat(-x, -y, -z, w)

    fun lengthSquared(): Float = x * x + y * y + z * z + w * w

    fun normalized(): Quat {
        val len = sqrt(lengthSquared())
        return if (len < MathUtil.EPSILON) IDENTITY else Quat(x / len, y / len, z / len, w / len)
    }

    fun inverse(): Quat {
        val l2 = lengthSquared()
        return if (l2 < MathUtil.EPSILON) IDENTITY else Quat(-x / l2, -y / l2, -z / l2, w / l2)
    }

    fun rotate(v: Vec3): Vec3 {
        val q = Vec3(x, y, z)
        val t = (q cross v) * 2f
        return v + t * w + (q cross t)
    }

    fun dot(o: Quat): Float = x * o.x + y * o.y + z * o.z + w * o.w

    fun slerp(to: Quat, t: Float): Quat {
        var end = to
        var cosTheta = this.dot(to)
        if (cosTheta < 0f) {
            end = Quat(-to.x, -to.y, -to.z, -to.w)
            cosTheta = -cosTheta
        }
        if (cosTheta > 0.9995f) {
            return Quat(
                x + (end.x - x) * t,
                y + (end.y - y) * t,
                z + (end.z - z) * t,
                w + (end.w - w) * t
            ).normalized()
        }
        val theta = acos(MathUtil.clamp(cosTheta, -1f, 1f))
        val sinTheta = sin(theta)
        val a = sin((1f - t) * theta) / sinTheta
        val b = sin(t * theta) / sinTheta
        return Quat(
            x * a + end.x * b,
            y * a + end.y * b,
            z * a + end.z * b,
            w * a + end.w * b
        ).normalized()
    }

    /** Matriks rotasi 4x4 column-major (gaya OpenGL). */
    fun toMat4(): FloatArray {
        val n = normalized()
        val xx = n.x * n.x
        val yy = n.y * n.y
        val zz = n.z * n.z
        val xy = n.x * n.y
        val xz = n.x * n.z
        val yz = n.y * n.z
        val wx = n.w * n.x
        val wy = n.w * n.y
        val wz = n.w * n.z
        val m = FloatArray(16)
        m[0] = 1f - 2f * (yy + zz)
        m[1] = 2f * (xy + wz)
        m[2] = 2f * (xz - wy)
        m[3] = 0f
        m[4] = 2f * (xy - wz)
        m[5] = 1f - 2f * (xx + zz)
        m[6] = 2f * (yz + wx)
        m[7] = 0f
        m[8] = 2f * (xz + wy)
        m[9] = 2f * (yz - wx)
        m[10] = 1f - 2f * (xx + yy)
        m[11] = 0f
        m[12] = 0f
        m[13] = 0f
        m[14] = 0f
        m[15] = 1f
        return m
    }

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        fun fromAxisAngle(axis: Vec3, angleRad: Float): Quat {
            val k = axis.normalized()
            if (k.lengthSquared() < MathUtil.EPSILON) return IDENTITY
            val half = angleRad * 0.5f
            val s = sin(half)
            return Quat(k.x * s, k.y * s, k.z * s, cos(half))
        }
    }
}

/** Operasi matriks 4x4 column-major (index = kolom * 4 + baris), kompatibel langsung dengan OpenGL. */
object Mat4Ops {

    fun identity(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f
    )

    fun perspective(fovYRad: Float, aspect: Float, near: Float, far: Float): FloatArray {
        val f = 1f / tan(fovYRad * 0.5f)
        val m = FloatArray(16)
        m[0] = f / aspect
        m[5] = f
        m[10] = (far + near) / (near - far)
        m[11] = -1f
        m[14] = (2f * far * near) / (near - far)
        return m
    }

    fun lookAt(eye: Vec3, center: Vec3, up: Vec3): FloatArray {
        val f = (center - eye).normalized()
        var s = (f cross up).normalized()
        if (s.lengthSquared() < MathUtil.EPSILON) {
            s = (f cross Vec3.UNIT_Z).normalized()
            if (s.lengthSquared() < MathUtil.EPSILON) s = Vec3.UNIT_X
        }
        val u = s cross f
        val m = FloatArray(16)
        m[0] = s.x
        m[1] = u.x
        m[2] = -f.x
        m[3] = 0f
        m[4] = s.y
        m[5] = u.y
        m[6] = -f.y
        m[7] = 0f
        m[8] = s.z
        m[9] = u.z
        m[10] = -f.z
        m[11] = 0f
        m[12] = -(s dot eye)
        m[13] = -(u dot eye)
        m[14] = f dot eye
        m[15] = 1f
        return m
    }

    /** Hasil = a * b (b diterapkan lebih dulu pada vektor kolom). */
    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(16)
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) {
                    sum += a[k * 4 + row] * b[col * 4 + k]
                }
                r[col * 4 + row] = sum
            }
        }
        return r
    }

    /** Invers matriks 4x4; mengembalikan null bila singular. */
    fun invertOrNull(m: FloatArray): FloatArray? {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] +
            m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] -
            m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] +
            m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] -
            m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] -
            m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] +
            m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] -
            m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] +
            m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] +
            m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] -
            m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] +
            m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] -
            m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] -
            m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] +
            m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] -
            m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] +
            m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]

        val det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (abs(det) < 1e-12f) return null
        val invDet = 1f / det
        for (i in 0 until 16) inv[i] *= invDet
        return inv
    }

    /** Invers matriks 4x4; bila singular mengembalikan matriks identitas. */
    fun invert(m: FloatArray): FloatArray = invertOrNull(m) ?: identity()

    fun translate(x: Float, y: Float, z: Float): FloatArray {
        val m = identity()
        m[12] = x
        m[13] = y
        m[14] = z
        return m
    }

    fun translate(v: Vec3): FloatArray = translate(v.x, v.y, v.z)

    fun scale(x: Float, y: Float, z: Float): FloatArray {
        val m = identity()
        m[0] = x
        m[5] = y
        m[10] = z
        return m
    }

    fun scale(v: Vec3): FloatArray = scale(v.x, v.y, v.z)

    /** Matriks model = T * R * S. */
    fun trs(position: Vec3, orientation: Quat, scale: Vec3): FloatArray {
        val r = orientation.toMat4()
        r[0] *= scale.x
        r[1] *= scale.x
        r[2] *= scale.x
        r[4] *= scale.y
        r[5] *= scale.y
        r[6] *= scale.y
        r[8] *= scale.z
        r[9] *= scale.z
        r[10] *= scale.z
        r[12] = position.x
        r[13] = position.y
        r[14] = position.z
        return r
    }

    /**
     * Normal matrix 3x3 (inverse-transpose dari 3x3 kiri-atas [model]) sebagai 9 float column-major.
     * Bila singular mengembalikan identitas 3x3.
     */
    fun normalMatrix3(model: FloatArray): FloatArray {
        val c0 = Vec3(model[0], model[1], model[2])
        val c1 = Vec3(model[4], model[5], model[6])
        val c2 = Vec3(model[8], model[9], model[10])
        val k0 = c1 cross c2
        val k1 = c2 cross c0
        val k2 = c0 cross c1
        val det = c0 dot k0
        if (abs(det) < 1e-12f) {
            return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        }
        val inv = 1f / det
        return floatArrayOf(
            k0.x * inv, k0.y * inv, k0.z * inv,
            k1.x * inv, k1.y * inv, k1.z * inv,
            k2.x * inv, k2.y * inv, k2.z * inv
        )
    }

    fun transformPoint(m: FloatArray, v: Vec3): Vec3 {
        val x = m[0] * v.x + m[4] * v.y + m[8] * v.z + m[12]
        val y = m[1] * v.x + m[5] * v.y + m[9] * v.z + m[13]
        val z = m[2] * v.x + m[6] * v.y + m[10] * v.z + m[14]
        val w = m[3] * v.x + m[7] * v.y + m[11] * v.z + m[15]
        return if (abs(w) < 1e-12f || abs(w - 1f) < 1e-7f) Vec3(x, y, z) else Vec3(x / w, y / w, z / w)
    }

    fun transformDirection(m: FloatArray, v: Vec3): Vec3 = Vec3(
        m[0] * v.x + m[4] * v.y + m[8] * v.z,
        m[1] * v.x + m[5] * v.y + m[9] * v.z,
        m[2] * v.x + m[6] * v.y + m[10] * v.z
    )

    /**
     * Membuat ray dunia dari koordinat layar piksel ([px], [py], origin kiri-atas) memakai
     * invers dari (projection * view).
     */
    fun screenToRay(
        px: Float,
        py: Float,
        viewportW: Float,
        viewportH: Float,
        invViewProj: FloatArray
    ): Ray {
        val ndcX = (2f * px / viewportW) - 1f
        val ndcY = 1f - (2f * py / viewportH)
        val near = transformPoint(invViewProj, Vec3(ndcX, ndcY, -1f))
        val far = transformPoint(invViewProj, Vec3(ndcX, ndcY, 1f))
        return Ray(near, (far - near).normalized())
    }
}

/** Ray dengan arah (sebaiknya ternormalisasi). Semua intersect mengembalikan jarak t >= 0 atau null. */
data class Ray(val origin: Vec3, val direction: Vec3) {

    fun pointAt(t: Float): Vec3 = origin + direction * t

    fun intersectSphere(center: Vec3, radius: Float): Float? {
        val oc = origin - center
        val a = direction dot direction
        val b = 2f * (oc dot direction)
        val c = (oc dot oc) - radius * radius
        val disc = b * b - 4f * a * c
        if (disc < 0f || a < MathUtil.EPSILON) return null
        val sq = sqrt(disc)
        val t0 = (-b - sq) / (2f * a)
        val t1 = (-b + sq) / (2f * a)
        return when {
            t0 >= 0f -> t0
            t1 >= 0f -> t1
            else -> null
        }
    }

    /** Box sejajar sumbu (AABB) dengan metode slab. */
    fun intersectBox(boxMin: Vec3, boxMax: Vec3): Float? {
        var tMin = Float.NEGATIVE_INFINITY
        var tMax = Float.POSITIVE_INFINITY
        val o = floatArrayOf(origin.x, origin.y, origin.z)
        val d = floatArrayOf(direction.x, direction.y, direction.z)
        val lo = floatArrayOf(boxMin.x, boxMin.y, boxMin.z)
        val hi = floatArrayOf(boxMax.x, boxMax.y, boxMax.z)
        for (i in 0 until 3) {
            if (abs(d[i]) < 1e-9f) {
                if (o[i] < lo[i] || o[i] > hi[i]) return null
            } else {
                val inv = 1f / d[i]
                var t1 = (lo[i] - o[i]) * inv
                var t2 = (hi[i] - o[i]) * inv
                if (t1 > t2) {
                    val tmp = t1
                    t1 = t2
                    t2 = tmp
                }
                if (t1 > tMin) tMin = t1
                if (t2 < tMax) tMax = t2
                if (tMin > tMax) return null
            }
        }
        return when {
            tMin >= 0f -> tMin
            tMax >= 0f -> tMax
            else -> null
        }
    }

    /** Box berorientasi: pusat [center], setengah ukuran [halfExtents], rotasi [orientation]. */
    fun intersectOrientedBox(center: Vec3, halfExtents: Vec3, orientation: Quat): Float? {
        val inv = orientation.inverse()
        val localOrigin = inv.rotate(origin - center)
        val localDir = inv.rotate(direction)
        return Ray(localOrigin, localDir).intersectBox(-halfExtents, halfExtents)
    }

    fun intersectPlane(planePoint: Vec3, planeNormal: Vec3): Float? {
        val denom = planeNormal dot direction
        if (abs(denom) < 1e-8f) return null
        val t = ((planePoint - origin) dot planeNormal) / denom
        return if (t >= 0f) t else null
    }

    /** Moller-Trumbore, dua sisi. */
    fun intersectTriangle(a: Vec3, b: Vec3, c: Vec3): Float? {
        val e1 = b - a
        val e2 = c - a
        val p = direction cross e2
        val det = e1 dot p
        if (abs(det) < 1e-9f) return null
        val invDet = 1f / det
        val tv = origin - a
        val u = (tv dot p) * invDet
        if (u < 0f || u > 1f) return null
        val q = tv cross e1
        val v = (direction dot q) * invDet
        if (v < 0f || u + v > 1f) return null
        val t = (e2 dot q) * invDet
        return if (t >= 0f) t else null
    }
}
