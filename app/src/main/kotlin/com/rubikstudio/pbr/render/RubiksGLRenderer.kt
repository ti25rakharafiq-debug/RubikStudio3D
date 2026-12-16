package com.rubikstudio.pbr.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import com.rubikstudio.pbr.core.CubieRenderData
import com.rubikstudio.pbr.core.Vec3
import com.rubikstudio.pbr.engine.PuzzleController
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * SATU-SATUNYA tempat yang menyentuh bentuk field kontrak core/engine.
 */
private object ContractAdapter {
    @Volatile
    private var cachedFinishName: String = "CRYSTAL_GLASS"

    @Volatile var puzzleName: String = ""
        private set

    private fun isBox(c: CubieRenderData): Boolean {
        val s = c.scale
        return c.meshKey == "CUBE_BEVEL" && maxOf(s.x, s.y, s.z) - minOf(s.x, s.y, s.z) > 0.02f
    }

    fun cubies(controller: PuzzleController): List<CubieRenderData> {
        val snap = controller.getSnapshot()
        cachedFinishName = snap.finish.name
        puzzleName = snap.puzzleType.name
        return snap.cubies
    }

    fun id(c: CubieRenderData): Int = c.id
    fun meshKey(c: CubieRenderData): String = if (isBox(c)) {
        "BOX_BEVEL_" + listOf(c.scale.x, c.scale.y, c.scale.z).joinToString("_") { Math.round(it * 100f).toString() }
    } else c.meshKey

    fun model(c: CubieRenderData): FloatArray {
        val x = c.orientation.x
        val y = c.orientation.y
        val z = c.orientation.z
        val w = c.orientation.w
        val xx = x * x
        val yy = y * y
        val zz = z * z
        val xy = x * y
        val xz = x * z
        val yz = y * z
        val wx = w * x
        val wy = w * y
        val wz = w * z

        val r00 = 1f - 2f * (yy + zz)
        val r01 = 2f * (xy + wz)
        val r02 = 2f * (xz - wy)

        val r10 = 2f * (xy - wz)
        val r11 = 1f - 2f * (xx + zz)
        val r12 = 2f * (yz + wx)

        val r20 = 2f * (xz + wy)
        val r21 = 2f * (yz - wx)
        val r22 = 1f - 2f * (xx + yy)

        val sx = if (isBox(c)) 1f else c.scale.x
        val sy = if (isBox(c)) 1f else c.scale.y
        val sz = if (isBox(c)) 1f else c.scale.z

        return floatArrayOf(
            r00 * sx, r01 * sx, r02 * sx, 0f,
            r10 * sy, r11 * sy, r12 * sy, 0f,
            r20 * sz, r21 * sz, r22 * sz, 0f,
            c.position.x, c.position.y, c.position.z, 1f
        )
    }

    fun finishName(c: CubieRenderData): String = cachedFinishName

    /** ARGB sticker untuk slot, atau null bila slot adalah badan/inti gelap. */
    fun faceArgb(c: CubieRenderData, slot: Int): Int? =
        c.faceColors.getOrNull(slot)
            ?.takeIf { it != com.rubikstudio.pbr.core.FaceColor.CORE_DARK }
            ?.argb
}

private val PIF: Float = Math.PI.toFloat()
private val TWO_PIF: Float = (Math.PI * 2.0).toFloat()

private fun wrapAngle(a: Float): Float {
    var r = a % TWO_PIF
    if (r > PIF) r -= TWO_PIF
    if (r < -PIF) r += TWO_PIF
    return r
}

/** Quaternion (x, y, z, w) ringan untuk orientasi kamera. */
private object QuatMath {
    fun axisAngle(x: Float, y: Float, z: Float, angle: Float): FloatArray {
        val s = sin(angle / 2f)
        return floatArrayOf(x * s, y * s, z * s, cos(angle / 2f))
    }
    fun mul(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]
    )
    fun normalize(q: FloatArray): FloatArray {
        val l = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3])
        return if (l < 1e-8f) floatArrayOf(0f, 0f, 0f, 1f) else floatArrayOf(q[0] / l, q[1] / l, q[2] / l, q[3] / l)
    }
    fun slerp(a: FloatArray, b: FloatArray, t: Float): FloatArray {
        var d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
        val bb = b.copyOf()
        if (d < 0f) { d = -d; for (i in 0 until 4) bb[i] = -bb[i] }
        if (d > 0.9995f) {
            return normalize(floatArrayOf(
                a[0] + (bb[0] - a[0]) * t, a[1] + (bb[1] - a[1]) * t,
                a[2] + (bb[2] - a[2]) * t, a[3] + (bb[3] - a[3]) * t
            ))
        }
        val th = acos(d)
        val s = sin(th)
        val w1 = sin((1f - t) * th) / s
        val w2 = sin(t * th) / s
        return normalize(floatArrayOf(
            a[0] * w1 + bb[0] * w2, a[1] * w1 + bb[1] * w2,
            a[2] * w1 + bb[2] * w2, a[3] * w1 + bb[3] * w2
        ))
    }
    /** Matriks rotasi 4x4 column-major. */
    fun toMatrix(q: FloatArray, m: FloatArray) {
        val x = q[0]; val y = q[1]; val z = q[2]; val w = q[3]
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val xw = x * w; val yw = y * w; val zw = z * w
        m[0] = 1f - 2f * (yy + zz); m[1] = 2f * (xy + zw); m[2] = 2f * (xz - yw); m[3] = 0f
        m[4] = 2f * (xy - zw); m[5] = 1f - 2f * (xx + zz); m[6] = 2f * (yz + xw); m[7] = 0f
        m[8] = 2f * (xz + yw); m[9] = 2f * (yz - xw); m[10] = 1f - 2f * (xx + yy); m[11] = 0f
        m[12] = 0f; m[13] = 0f; m[14] = 0f; m[15] = 1f
    }
}

private class GpuMesh(val vao: Int, val indexCount: Int)

private class PickHit(val cubieId: Int, val normal: FloatArray, val point: FloatArray)

private enum class TouchMode { NONE, PIECE_PENDING, PIECE_DONE, ORBIT, TWO_FINGER }

/** Memilih konfigurasi EGL ES3 dengan MSAA (fallback bertahap ke tanpa MSAA). */
private class MsaaConfigChooser(private val samples: Int) : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun attempt(s: Int): EGLConfig? {
            val spec = intArrayOf(
                EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8, EGL10.EGL_DEPTH_SIZE, 24,
                EGL10.EGL_RENDERABLE_TYPE, 0x40,
                EGL10.EGL_SAMPLE_BUFFERS, if (s > 0) 1 else 0,
                EGL10.EGL_SAMPLES, s,
                EGL10.EGL_NONE
            )
            val num = IntArray(1)
            if (!egl.eglChooseConfig(display, spec, null, 0, num) || num[0] <= 0) return null
            val cfgs = arrayOfNulls<EGLConfig>(num[0])
            if (!egl.eglChooseConfig(display, spec, cfgs, num[0], num)) return null
            return cfgs[0]
        }
        return attempt(samples) ?: attempt(2) ?: attempt(0)
            ?: throw IllegalStateException("Tidak ada EGLConfig ES3 yang cocok")
    }
}

class RubiksGLRenderer(private val controller: PuzzleController) : GLSurfaceView.Renderer {

    companion object {
        const val MIN_ZOOM = 3.6f
        const val MAX_ZOOM = 9.5f
        const val DEFAULT_ZOOM = 6.4f
        const val SWIPE_THRESHOLD_PX = 18f
        private const val FOV_Y_DEG = 56f
        private const val MAX_RATIO = 3.8f
        private const val INERTIA_DAMPING = 4.2f
        private const val RESET_DURATION_SEC = 0.55f
        private const val FLOOR_HALF_SIZE = 7.5f
        private const val MAX_ANG_VEL = 11f
        private const val DEFAULT_YAW = -0.65f
        private const val DEFAULT_PITCH = 0.48f
    }

    /** Tampilkan inti mekanik hitam + cincin emas/krom. */
    @Volatile var showInnerCore: Boolean = true
    @Volatile var coreScale: Float = 1f

    // ---------------- state kamera (dilindungi lock) ----------------
    // Menggunakan dekomposisi horizon-locked (yaw, pitch, roll) sehingga orbit 1-jari tidak pernah
    // menumpuk kemiringan sumbu Z (anti-nyerong), sedangkan 2-jari mengontrol zoom + roll + orbit 360°.
    private val lock = Any()
    private var yaw = DEFAULT_YAW
    private var pitch = DEFAULT_PITCH
    private var roll = 0f
    private var camQ: FloatArray = composeCamQ(DEFAULT_YAW, DEFAULT_PITCH, 0f)
    private var zoom = 1f // rasio jarak terhadap jarak default
    @Volatile private var minRatio = 0.2f
    private var radius = 2.6f
    private var floorR = FLOOR_HALF_SIZE
    private var boundsKey = ""
    private var tapCandidate = false
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var velYaw = 0f
    private var velPitch = 0f
    private var dragging = false
    private var resetting = false
    private var resetT = 0f
    private var resetFromYaw = DEFAULT_YAW
    private var resetFromPitch = DEFAULT_PITCH
    private var resetFromRoll = 0f
    private var resetFromZoom = 1f
    private var viewportW = 1
    private var viewportH = 1
    private val invViewProj = FloatArray(16)
    private val camRot = FloatArray(16)
    private var hasMatrices = false

    // ---------------- state GL (hanya GL thread) ----------------
    private var program: PbrShaderProgram? = null
    private val gpuMeshes = HashMap<String, GpuMesh>()
    private val viewM = FloatArray(16)
    private val projM = FloatArray(16)
    private val vpM = FloatArray(16)
    private val tmpM = FloatArray(16)
    private val mirrorM = FloatArray(16)
    private val modelM = FloatArray(16)
    private val faceColorBuf = FloatArray(48)
    private val noColors = FloatArray(48)
    private var lastFrameNs = 0L
    private var floorY = -1.6f

    // ---------------- picking ----------------
    private val meshCache = ConcurrentHashMap<String, MeshData>()
    @Volatile private var pickList: List<CubieRenderData> = emptyList()
    private val pendingActions = ConcurrentLinkedQueue<Runnable>()

    // ---------------- state sentuh (UI thread) ----------------
    private var touchMode = TouchMode.NONE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastMoveTime = 0L
    private var hitCubieId = -1
    private var hitNormal = FloatArray(3)
    private var hitPoint = FloatArray(3)
    private var pinchLastDist = 0f
    private var pinchLastAngle = 0f
    private var pinchLastMidX = 0f
    private var pinchLastMidY = 0f

    private fun composeCamQ(y: Float, p: Float, r: Float): FloatArray {
        val qYaw = QuatMath.axisAngle(0f, 1f, 0f, y)
        val qPitch = QuatMath.axisAngle(1f, 0f, 0f, p)
        val qRoll = QuatMath.axisAngle(0f, 0f, 1f, r)
        return QuatMath.normalize(QuatMath.mul(qRoll, QuatMath.mul(qPitch, qYaw)))
    }

    // =====================================================================
    // API publik
    // =====================================================================

    /** Pasang renderer + MSAA + gesture ke GLSurfaceView (panggil sekali sebelum tampil). */
    fun attachTo(view: GLSurfaceView) {
        view.setEGLContextClientVersion(3)
        view.setEGLConfigChooser(MsaaConfigChooser(4))
        view.setRenderer(this)
        view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        view.setOnTouchListener { _, e -> onTouchEvent(e) }
    }

    /** factor > 1 memperbesar, factor < 1 memperkecil. */
    fun zoomBy(factor: Float) {
        if (factor <= 0f) return
        synchronized(lock) {
            resetting = false
            zoom = (zoom / factor).coerceIn(minRatio, MAX_RATIO)
        }
    }

    fun zoomIn() = zoomBy(1.18f)
    fun zoomOut() = zoomBy(1f / 1.18f)

    /** 1.0 = tampilan default; > 1 lebih dekat; < 1 lebih jauh. */
    fun getZoomRatio(): Float = synchronized(lock) { 1f / zoom }

    /** Animasi mulus kembali ke orientasi & zoom awal. */
    fun resetCamera() {
        synchronized(lock) {
            resetFromYaw = wrapAngle(yaw)
            resetFromPitch = wrapAngle(pitch)
            resetFromRoll = wrapAngle(roll)
            resetFromZoom = zoom
            resetT = 0f
            resetting = true
            velYaw = 0f
            velPitch = 0f
        }
    }

    // =====================================================================
    // GLSurfaceView.Renderer
    // =====================================================================

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        gpuMeshes.clear()
        program = PbrShaderProgram()
        lastFrameNs = 0L
        boundsKey = ""
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        synchronized(lock) {
            viewportW = max(width, 1)
            viewportH = max(height, 1)
        }
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val prog = program ?: return
        val now = System.nanoTime()
        var dt = if (lastFrameNs == 0L) 0.016f else (now - lastFrameNs) / 1_000_000_000f
        lastFrameNs = now
        dt = dt.coerceIn(0.0005f, 0.05f)

        while (true) {
            val a = pendingActions.poll() ?: break
            a.run()
        }
        controller.update(dt)
        val cubies = ContractAdapter.cubies(controller)
        pickList = cubies
        updateBounds(cubies)

        stepCamera(dt)
        val camPos = buildCameraMatrices()

        val w: Int
        val h: Int
        synchronized(lock) { w = viewportW; h = viewportH }

        prog.use()
        prog.setMat4("uViewProj", vpM)
        prog.setVec3("uCamPos", camPos[0], camPos[1], camPos[2])
        prog.setFloat("uAspect", w.toFloat() / h.toFloat())
        prog.setFloat("uFloorY", floorY)
        prog.setFloat("uFloorR", floorR)
        val fade = ((camPos[1] - floorY) / 2.0f).coerceIn(0f, 1f)
        prog.setFloat("uFloorFade", fade)

        GLES30.glClearColor(0.03f, 0.035f, 0.045f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // --- latar radial dark-slate ---
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(0)
        prog.setInt("uMode", 1)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

        // --- lantai + refleksi ---
        if (fade > 0.01f) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            prog.setInt("uMode", 2)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

            Matrix.setIdentityM(mirrorM, 0)
            mirrorM[5] = -1f
            mirrorM[13] = 2f * floorY
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDepthMask(true)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
            GLES30.glCullFace(GLES30.GL_BACK)
            GLES30.glFrontFace(GLES30.GL_CW)
            prog.setInt("uMode", 3)
            drawCore(prog, true)
            drawCubies(prog, cubies, wantGlass = false, mirror = true)
            drawCubies(prog, cubies, wantGlass = true, mirror = true)
            GLES30.glFrontFace(GLES30.GL_CCW)
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        }

        // --- Rubik asli: inti -> bodi buram -> kaca terurut ---
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(true)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glDisable(GLES30.GL_BLEND)
        prog.setInt("uMode", 0)
        drawCore(prog, false)
        drawCubies(prog, cubies, wantGlass = false, mirror = false)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)
        drawCubies(prog, cubies, wantGlass = true, mirror = false)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindVertexArray(0)
    }

    // =====================================================================
    // Menggambar
    // =====================================================================

    private fun drawCore(prog: PbrShaderProgram, mirror: Boolean) {
        if (!showInnerCore) return
        Matrix.setIdentityM(modelM, 0)
        val s = coreScale
        Matrix.scaleM(modelM, 0, s, s, s)
        if (mirror) {
            System.arraycopy(modelM, 0, tmpM, 0, 16)
            Matrix.multiplyMM(modelM, 0, mirrorM, 0, tmpM, 0)
        }
        drawMesh(prog, BevelMeshBuilder.KEY_INNER_CORE, modelM, FinishParams.PLASTIC, noColors)
    }

    private fun viewDepth(c: CubieRenderData): Float {
        val m = ContractAdapter.model(c)
        return viewM[2] * m[12] + viewM[6] * m[13] + viewM[10] * m[14] + viewM[14]
    }

    private fun drawCubies(prog: PbrShaderProgram, cubies: List<CubieRenderData>, wantGlass: Boolean, mirror: Boolean) {
        val list = ArrayList<CubieRenderData>(cubies.size)
        for (c in cubies) {
            val fin = FinishParams.fromName(ContractAdapter.finishName(c))
            if (fin.isGlass == wantGlass) list.add(c)
        }
        if (list.isEmpty()) return
        if (wantGlass && !mirror) list.sortBy { viewDepth(it) } // jauh -> dekat
        for (c in list) {
            val src = ContractAdapter.model(c)
            if (mirror) Matrix.multiplyMM(modelM, 0, mirrorM, 0, src, 0)
            else System.arraycopy(src, 0, modelM, 0, 16)
            fillFaceColors(c, faceColorBuf)
            drawMesh(prog, ContractAdapter.meshKey(c), modelM,
                FinishParams.fromName(ContractAdapter.finishName(c)), faceColorBuf)
        }
    }

    private fun fillFaceColors(c: CubieRenderData, out: FloatArray) {
        for (s in 0 until 12) {
            val o = s * 4
            val argb = ContractAdapter.faceArgb(c, s)
            if (argb == null) {
                out[o] = 0f; out[o + 1] = 0f; out[o + 2] = 0f; out[o + 3] = 0f
            } else {
                out[o] = ((argb shr 16) and 0xFF) / 255f
                out[o + 1] = ((argb shr 8) and 0xFF) / 255f
                out[o + 2] = (argb and 0xFF) / 255f
                out[o + 3] = 1f
            }
        }
    }

    private fun drawMesh(prog: PbrShaderProgram, key: String, model: FloatArray, fin: FinishParams, colors: FloatArray) {
        val g = gpuMesh(key)
        prog.setMat4("uModel", model)
        prog.applyFinish(fin)
        prog.setVec4Array("uFaceColors", colors)
        GLES30.glBindVertexArray(g.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, g.indexCount, GLES30.GL_UNSIGNED_INT, 0)
    }

    private fun meshFor(key: String): MeshData = meshCache.getOrPut(key) { BevelMeshBuilder.build(key) }

    private fun gpuMesh(key: String): GpuMesh = gpuMeshes.getOrPut(key) {
        val data = meshFor(key)
        val ids = IntArray(3)
        GLES30.glGenVertexArrays(1, ids, 0)
        GLES30.glGenBuffers(2, ids, 1)
        GLES30.glBindVertexArray(ids[0])

        val vb = ByteBuffer.allocateDirect(data.vertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vb.put(data.vertices).position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[1])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.vertices.size * 4, vb, GLES30.GL_STATIC_DRAW)

        val ib = ByteBuffer.allocateDirect(data.indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        ib.put(data.indices).position(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[2])
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, data.indices.size * 4, ib, GLES30.GL_STATIC_DRAW)

        val stride = BevelMeshBuilder.STRIDE_BYTES
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, BevelMeshBuilder.OFFSET_POSITION_BYTES)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, BevelMeshBuilder.OFFSET_NORMAL_BYTES)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, BevelMeshBuilder.OFFSET_UV_BYTES)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, BevelMeshBuilder.OFFSET_SLOT_BYTES)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, stride, BevelMeshBuilder.OFFSET_AO_BYTES)
        for (a in 0..4) GLES30.glEnableVertexAttribArray(a)
        GLES30.glBindVertexArray(0)
        GpuMesh(ids[0], data.indices.size)
    }

    /** Radius bola pembatas dari seluruh vertex; dihitung ulang hanya saat puzzle berganti. */
    private fun updateBounds(cubies: List<CubieRenderData>) {
        val key = ContractAdapter.puzzleName + ":" + cubies.size
        if (cubies.isEmpty() || key == boundsKey) return
        var r2 = 0f
        var maxY = 0f
        for (c in cubies) {
            val m = ContractAdapter.model(c)
            val v = meshFor(ContractAdapter.meshKey(c)).vertices
            for (i in v.indices step BevelMeshBuilder.STRIDE_FLOATS) {
                val x = m[0] * v[i] + m[4] * v[i + 1] + m[8] * v[i + 2] + m[12]
                val y = m[1] * v[i] + m[5] * v[i + 1] + m[9] * v[i + 2] + m[13]
                val z = m[2] * v[i] + m[6] * v[i + 1] + m[10] * v[i + 2] + m[14]
                r2 = max(r2, x * x + y * y + z * z)
                maxY = max(maxY, abs(y))
            }
        }
        radius = sqrt(r2)
        floorY = -(maxY + 0.12f)
        floorR = max(FLOOR_HALF_SIZE, radius * 2.9f)
        if (boundsKey.isNotEmpty()) synchronized(lock) { zoom = 1f; resetting = false }
        boundsKey = key
    }

    // =====================================================================
    // Kamera 360° Horizon-Locked (Anti-Nyerong)
    // =====================================================================

    /** Menerapkan geseran layar (dx, dy) dalam radian ke (yaw, pitch) tanpa menghasilkan roll liar. */
    private fun applyScreenOrbit(dYawScreen: Float, dPitchScreen: Float) {
        val cr = cos(roll)
        val sr = sin(roll)
        // Kompensasi bila pengguna sengaja memutar roll dengan 2 jari agar arah geser layar tetap konsisten
        val sdx = dYawScreen * cr + dPitchScreen * sr
        val sdy = -dYawScreen * sr + dPitchScreen * cr
        pitch = wrapAngle(pitch + sdy)
        val hemi = if (cos(pitch) >= 0f) 1f else -1f
        yaw = wrapAngle(yaw + sdx * hemi)
        camQ = composeCamQ(yaw, pitch, roll)
    }

    private fun stepCamera(dt: Float) {
        synchronized(lock) {
            if (resetting) {
                resetT += dt / RESET_DURATION_SEC
                val t = min(resetT, 1f)
                val e = t * t * (3f - 2f * t)
                yaw = resetFromYaw + wrapAngle(DEFAULT_YAW - resetFromYaw) * e
                pitch = resetFromPitch + wrapAngle(DEFAULT_PITCH - resetFromPitch) * e
                roll = resetFromRoll + wrapAngle(0f - resetFromRoll) * e
                camQ = composeCamQ(yaw, pitch, roll)
                zoom = resetFromZoom + (1f - resetFromZoom) * e
                velYaw = 0f; velPitch = 0f
                if (t >= 1f) {
                    yaw = DEFAULT_YAW
                    pitch = DEFAULT_PITCH
                    roll = 0f
                    camQ = composeCamQ(yaw, pitch, roll)
                    resetting = false
                }
            } else if (!dragging) {
                val speed = hypot(velYaw, velPitch)
                if (speed > 0.015f) {
                    pitch = wrapAngle(pitch + velPitch * dt)
                    yaw = wrapAngle(yaw + velYaw * dt)
                    camQ = composeCamQ(yaw, pitch, roll)
                    val decay = exp(-INERTIA_DAMPING * dt)
                    velYaw *= decay
                    velPitch *= decay
                } else {
                    velYaw = 0f; velPitch = 0f
                }
            }
        }
    }

    /** Membangun view/proj/viewProj, menyimpan invers untuk raycast; mengembalikan posisi kamera dunia. */
    private fun buildCameraMatrices(): FloatArray {
        val q: FloatArray
        val zm: Float
        val w: Int
        val h: Int
        synchronized(lock) {
            q = camQ.copyOf()
            w = viewportW; h = viewportH
            val aspect = w.toFloat() / h.toFloat()
            val half = atan(tan(Math.toRadians(FOV_Y_DEG * 0.5).toFloat()) * min(1f, aspect))
            val def = radius / sin(half) * 1.42f
            minRatio = radius * 1.25f / def
            zoom = zoom.coerceIn(minRatio, MAX_RATIO)
            zm = def * zoom
        }
        val rot = FloatArray(16)
        QuatMath.toMatrix(q, rot)
        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, 0f, 0f, -zm)
        Matrix.multiplyMM(viewM, 0, tmpM, 0, rot, 0)
        Matrix.perspectiveM(projM, 0, FOV_Y_DEG, w.toFloat() / h.toFloat(), 0.2f, max(120f, zm + floorR + radius))
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)
        synchronized(lock) {
            hasMatrices = Matrix.invertM(invViewProj, 0, vpM, 0)
            System.arraycopy(rot, 0, camRot, 0, 16)
        }
        return floatArrayOf(zm * rot[2], zm * rot[6], zm * rot[10])
    }

    // =====================================================================
    // Raycasting
    // =====================================================================

    private fun screenRay(px: Float, py: Float, o: FloatArray, d: FloatArray): Boolean {
        val inv = FloatArray(16)
        var w = 1
        var h = 1
        synchronized(lock) {
            if (!hasMatrices) return false
            System.arraycopy(invViewProj, 0, inv, 0, 16)
            w = viewportW; h = viewportH
        }
        val nx = 2f * px / w - 1f
        val ny = 1f - 2f * py / h
        val n4 = FloatArray(4)
        val f4 = FloatArray(4)
        Matrix.multiplyMV(n4, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(f4, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        if (abs(n4[3]) < 1e-9f || abs(f4[3]) < 1e-9f) return false
        for (i in 0 until 3) { n4[i] /= n4[3]; f4[i] /= f4[3] }
        val dx = f4[0] - n4[0]; val dy = f4[1] - n4[1]; val dz = f4[2] - n4[2]
        val l = sqrt(dx * dx + dy * dy + dz * dz)
        if (l < 1e-9f) return false
        o[0] = n4[0]; o[1] = n4[1]; o[2] = n4[2]
        d[0] = dx / l; d[1] = dy / l; d[2] = dz / l
        return true
    }

    /** Möller–Trumbore dua sisi; mengembalikan t (>0) atau -1, normal geometri di [nOut]. */
    private fun rayTriangle(
        ox: Float, oy: Float, oz: Float, dx: Float, dy: Float, dz: Float,
        v: FloatArray, i0: Int, i1: Int, i2: Int, nOut: FloatArray
    ): Float {
        val s = BevelMeshBuilder.STRIDE_FLOATS
        val a = i0 * s; val b = i1 * s; val c = i2 * s
        val e1x = v[b] - v[a]; val e1y = v[b + 1] - v[a + 1]; val e1z = v[b + 2] - v[a + 2]
        val e2x = v[c] - v[a]; val e2y = v[c + 1] - v[a + 1]; val e2z = v[c + 2] - v[a + 2]
        val px = dy * e2z - dz * e2y
        val py = dz * e2x - dx * e2z
        val pz = dx * e2y - dy * e2x
        val det = e1x * px + e1y * py + e1z * pz
        if (abs(det) < 1e-9f) return -1f
        val inv = 1f / det
        val tx = ox - v[a]; val ty = oy - v[a + 1]; val tz = oz - v[a + 2]
        val u = (tx * px + ty * py + tz * pz) * inv
        if (u < 0f || u > 1f) return -1f
        val qx = ty * e1z - tz * e1y
        val qy = tz * e1x - tx * e1z
        val qz = tx * e1y - ty * e1x
        val w = (dx * qx + dy * qy + dz * qz) * inv
        if (w < 0f || u + w > 1f) return -1f
        val t = (e2x * qx + e2y * qy + e2z * qz) * inv
        if (t <= 1e-5f) return -1f
        nOut[0] = e1y * e2z - e1z * e2y
        nOut[1] = e1z * e2x - e1x * e2z
        nOut[2] = e1x * e2y - e1y * e2x
        return t
    }

    private fun pickAt(px: Float, py: Float): PickHit? {
        val o = FloatArray(3)
        val d = FloatArray(3)
        if (!screenRay(px, py, o, d)) return null
        var bestT = Float.MAX_VALUE
        var best: PickHit? = null
        val inv = FloatArray(16)
        val nTri = FloatArray(3)
        for (c in pickList) {
            val key = ContractAdapter.meshKey(c)
            if (key == BevelMeshBuilder.KEY_INNER_CORE) continue
            val mesh = meshFor(key)
            val model = ContractAdapter.model(c)
            if (!Matrix.invertM(inv, 0, model, 0)) continue
            val lo = FloatArray(4)
            val ld = FloatArray(4)
            Matrix.multiplyMV(lo, 0, inv, 0, floatArrayOf(o[0], o[1], o[2], 1f), 0)
            Matrix.multiplyMV(ld, 0, inv, 0, floatArrayOf(d[0], d[1], d[2], 0f), 0)
            val idx = mesh.indices
            var cT = Float.MAX_VALUE
            val cN = FloatArray(3)
            var k = 0
            while (k + 2 < idx.size) {
                val t = rayTriangle(lo[0], lo[1], lo[2], ld[0], ld[1], ld[2],
                    mesh.vertices, idx[k], idx[k + 1], idx[k + 2], nTri)
                if (t > 0f && t < cT) {
                    cT = t
                    cN[0] = nTri[0]; cN[1] = nTri[1]; cN[2] = nTri[2]
                }
                k += 3
            }
            if (cT < bestT) {
                var nl = floatArrayOf(cN[0], cN[1], cN[2])
                val nlLen = sqrt(nl[0] * nl[0] + nl[1] * nl[1] + nl[2] * nl[2])
                if (nlLen < 1e-12f) continue
                nl = floatArrayOf(nl[0] / nlLen, nl[1] / nlLen, nl[2] / nlLen)
                if (nl[0] * ld[0] + nl[1] * ld[1] + nl[2] * ld[2] > 0f) {
                    nl = floatArrayOf(-nl[0], -nl[1], -nl[2])
                }
                if (mesh.snapNormalToAxis) {
                    val ax = abs(nl[0]); val ay = abs(nl[1]); val az = abs(nl[2])
                    nl = when {
                        ax >= ay && ax >= az -> floatArrayOf(if (nl[0] >= 0f) 1f else -1f, 0f, 0f)
                        ay >= az -> floatArrayOf(0f, if (nl[1] >= 0f) 1f else -1f, 0f)
                        else -> floatArrayOf(0f, 0f, if (nl[2] >= 0f) 1f else -1f)
                    }
                }
                var wx = inv[0] * nl[0] + inv[1] * nl[1] + inv[2] * nl[2]
                var wy = inv[4] * nl[0] + inv[5] * nl[1] + inv[6] * nl[2]
                var wz = inv[8] * nl[0] + inv[9] * nl[1] + inv[10] * nl[2]
                val wl = sqrt(wx * wx + wy * wy + wz * wz)
                if (wl < 1e-9f) continue
                wx /= wl; wy /= wl; wz /= wl
                bestT = cT
                best = PickHit(
                    ContractAdapter.id(c),
                    floatArrayOf(wx, wy, wz),
                    floatArrayOf(o[0] + d[0] * cT, o[1] + d[1] * cT, o[2] + d[2] * cT)
                )
            }
        }
        return best
    }

    // =====================================================================
    // Gesture (1-Jari Orbit / Swipe + 2-Jari Pinch, Twist & Orbit 360°)
    // =====================================================================

    private fun pointerDistance(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        return hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
    }

    private fun pointerAngle(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        return atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0))
    }

    private fun resolveSwipe(x: Float, y: Float) {
        val n = hitNormal
        var dir: FloatArray? = null
        val o = FloatArray(3)
        val d = FloatArray(3)
        if (screenRay(x, y, o, d)) {
            val denom = d[0] * n[0] + d[1] * n[1] + d[2] * n[2]
            if (abs(denom) > 0.08f) {
                val t = ((hitPoint[0] - o[0]) * n[0] + (hitPoint[1] - o[1]) * n[1] + (hitPoint[2] - o[2]) * n[2]) / denom
                if (t > 0f) {
                    dir = floatArrayOf(
                        o[0] + d[0] * t - hitPoint[0],
                        o[1] + d[1] * t - hitPoint[1],
                        o[2] + d[2] * t - hitPoint[2]
                    )
                }
            }
        }
        if (dir == null || sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]) < 1e-4f) {
            val rot = FloatArray(16)
            synchronized(lock) { System.arraycopy(camRot, 0, rot, 0, 16) }
            val sdx = x - downX
            val sdy = y - downY
            val rx = rot[0]; val ry = rot[4]; val rz = rot[8]
            val ux = rot[1]; val uy = rot[5]; val uz = rot[9]
            var fx = rx * sdx - ux * sdy
            var fy = ry * sdx - uy * sdy
            var fz = rz * sdx - uz * sdy
            val dn = fx * n[0] + fy * n[1] + fz * n[2]
            fx -= n[0] * dn; fy -= n[1] * dn; fz -= n[2] * dn
            dir = floatArrayOf(fx, fy, fz)
        }
        val len = sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2])
        if (len < 1e-6f) return
        val id = hitCubieId
        val faceN = Vec3(n[0], n[1], n[2])
        val swipe = Vec3(dir[0] / len, dir[1] / len, dir[2] / len)
        pendingActions.add(Runnable { controller.handleSurfaceSwipe(id, faceN, swipe) })
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                lastX = event.x; lastY = event.y
                lastMoveTime = event.eventTime
                synchronized(lock) {
                    velYaw = 0f; velPitch = 0f
                    resetting = false
                    dragging = true
                }
                val hit = pickAt(event.x, event.y)
                tapCandidate = hit == null
                if (hit != null) {
                    hitCubieId = hit.cubieId
                    hitNormal = hit.normal
                    hitPoint = hit.point
                    touchMode = TouchMode.PIECE_PENDING
                } else {
                    touchMode = TouchMode.ORBIT
                    // double-tap di area kosong = reset kamera
                    if (event.eventTime - lastTapTime < 300L &&
                        hypot(event.x - lastTapX, event.y - lastTapY) < SWIPE_THRESHOLD_PX * 4f) {
                        lastTapTime = 0L
                        tapCandidate = false
                        touchMode = TouchMode.NONE
                        synchronized(lock) { dragging = false }
                        resetCamera()
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                tapCandidate = false
                if (event.pointerCount >= 2) {
                    // 2 jari di layar (baik dari area kosong maupun dari atas kubus):
                    // aktifkan mode 2-jari presisi (cubit zoom + putar twist + geser orbit 360°).
                    touchMode = TouchMode.TWO_FINGER
                    pinchLastDist = pointerDistance(event)
                    pinchLastAngle = pointerAngle(event)
                    pinchLastMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    pinchLastMidY = (event.getY(0) + event.getY(1)) * 0.5f
                    lastMoveTime = event.eventTime
                    synchronized(lock) {
                        velYaw = 0f; velPitch = 0f
                        resetting = false
                        dragging = true
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > SWIPE_THRESHOLD_PX) tapCandidate = false
                when (touchMode) {
                    TouchMode.PIECE_PENDING -> {
                        if (hypot(event.x - downX, event.y - downY) > SWIPE_THRESHOLD_PX) {
                            touchMode = TouchMode.PIECE_DONE
                            resolveSwipe(event.x, event.y)
                        }
                    }
                    TouchMode.ORBIT -> {
                        val dx = event.x - lastX
                        val dy = event.y - lastY
                        val dtSec = max((event.eventTime - lastMoveTime) / 1000f, 0.001f)
                        var scale = PIF
                        synchronized(lock) { scale = PIF / min(viewportW, viewportH).toFloat() }
                        val dYawScreen = dx * scale
                        val dPitchScreen = dy * scale
                        synchronized(lock) {
                            val prevYaw = yaw
                            val prevPitch = pitch
                            applyScreenOrbit(dYawScreen, dPitchScreen)
                            val actualDYaw = wrapAngle(yaw - prevYaw)
                            val actualDPitch = wrapAngle(pitch - prevPitch)
                            velYaw = (velYaw * 0.45f + 0.55f * (actualDYaw / dtSec)).coerceIn(-MAX_ANG_VEL, MAX_ANG_VEL)
                            velPitch = (velPitch * 0.45f + 0.55f * (actualDPitch / dtSec)).coerceIn(-MAX_ANG_VEL, MAX_ANG_VEL)
                        }
                        lastX = event.x; lastY = event.y
                        lastMoveTime = event.eventTime
                    }
                    TouchMode.TWO_FINGER -> {
                        if (event.pointerCount >= 2) {
                            val dist = pointerDistance(event)
                            val angle = pointerAngle(event)
                            val midX = (event.getX(0) + event.getX(1)) * 0.5f
                            val midY = (event.getY(0) + event.getY(1)) * 0.5f

                            val dMidX = midX - pinchLastMidX
                            val dMidY = midY - pinchLastMidY
                            val dTwist = wrapAngle(angle - pinchLastAngle)

                            var scale = PIF
                            synchronized(lock) { scale = PIF / min(viewportW, viewportH).toFloat() }

                            synchronized(lock) {
                                // 1. Zoom cubit halus
                                if (pinchLastDist > 1f && dist > 1f) {
                                    zoom = (zoom * pinchLastDist / dist).coerceIn(minRatio, MAX_RATIO)
                                }
                                // 2. Putar 2-jari (roll sesuai arah putaran kedua jari)
                                roll = wrapAngle(roll - dTwist)
                                // 3. Geser titik tengah 2 jari = orbit 360° presisi ke segala arah
                                applyScreenOrbit(dMidX * scale * 1.15f, dMidY * scale * 1.15f)
                            }
                            pinchLastDist = dist
                            pinchLastAngle = angle
                            pinchLastMidX = midX
                            pinchLastMidY = midY
                            lastMoveTime = event.eventTime
                        }
                    }
                    else -> {}
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount == 2) {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    lastX = event.getX(remaining)
                    lastY = event.getY(remaining)
                    lastMoveTime = event.eventTime
                    touchMode = TouchMode.ORBIT
                    synchronized(lock) { velYaw = 0f; velPitch = 0f }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP && tapCandidate &&
                    event.eventTime - event.downTime < 250L) {
                    lastTapTime = event.eventTime
                    lastTapX = downX
                    lastTapY = downY
                }
                synchronized(lock) {
                    dragging = false
                    if (event.eventTime - lastMoveTime > 85L || touchMode != TouchMode.ORBIT) {
                        velYaw = 0f; velPitch = 0f
                    }
                }
                touchMode = TouchMode.NONE
            }
        }
        return true
    }
}
