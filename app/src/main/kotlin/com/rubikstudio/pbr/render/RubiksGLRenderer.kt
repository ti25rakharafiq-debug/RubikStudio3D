package com.rubikstudio.pbr.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import com.rubikstudio.pbr.core.CameraFramingSpec
import com.rubikstudio.pbr.core.CubieRenderData
import com.rubikstudio.pbr.core.PuzzleCatalog
import com.rubikstudio.pbr.core.PuzzleType
import com.rubikstudio.pbr.core.Quat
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
import kotlin.math.atan
import kotlin.math.atan2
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

    @Volatile var puzzleType: PuzzleType? = null
        private set

    private fun isBox(c: CubieRenderData): Boolean {
        if (c.customMeshKey != null) return false
        val s = c.scale
        return c.meshKey == "CUBE_BEVEL" && maxOf(s.x, s.y, s.z) - minOf(s.x, s.y, s.z) > 0.02f
    }

    fun cubies(controller: PuzzleController): List<CubieRenderData> {
        val snap = controller.getSnapshot()
        cachedFinishName = snap.finish.name
        puzzleName = snap.puzzleType.name
        puzzleType = snap.puzzleType
        return snap.cubies
    }

    fun id(c: CubieRenderData): Int = c.id

    /** customMeshKey (Contract v2.1) didahulukan sebelum jalur mesh bawaan. */
    fun meshKey(c: CubieRenderData): String {
        val custom = c.customMeshKey
        if (custom != null) return custom
        return if (isBox(c)) {
            "BOX_BEVEL_" + listOf(c.scale.x, c.scale.y, c.scale.z).joinToString("_") { Math.round(it * 100f).toString() }
        } else c.meshKey
    }

    fun modelInto(c: CubieRenderData, out: FloatArray) {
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

        val box = isBox(c)
        val sx = if (box) 1f else c.scale.x
        val sy = if (box) 1f else c.scale.y
        val sz = if (box) 1f else c.scale.z

        out[0] = (1f - 2f * (yy + zz)) * sx
        out[1] = 2f * (xy + wz) * sx
        out[2] = 2f * (xz - wy) * sx
        out[3] = 0f
        out[4] = 2f * (xy - wz) * sy
        out[5] = (1f - 2f * (xx + zz)) * sy
        out[6] = 2f * (yz + wx) * sy
        out[7] = 0f
        out[8] = 2f * (xz + wy) * sz
        out[9] = 2f * (yz - wx) * sz
        out[10] = (1f - 2f * (xx + yy)) * sz
        out[11] = 0f
        out[12] = c.position.x
        out[13] = c.position.y
        out[14] = c.position.z
        out[15] = 1f
    }

    fun model(c: CubieRenderData): FloatArray {
        val m = FloatArray(16)
        modelInto(c, m)
        return m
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
        private const val INERTIA_DAMPING = 4.2f
        private const val RESET_DURATION_SEC = 0.55f
        private const val FLOOR_HALF_SIZE = 7.5f
        private const val MAX_ANG_VEL = 11f
        private const val DEFAULT_YAW = -0.65f
        private const val DEFAULT_PITCH = 0.48f
        private const val RADIUS_SMOOTH_RATE = 6f
    }

    /** Tampilkan inti mekanik hitam + cincin emas/krom. */
    @Volatile var showInnerCore: Boolean = true
    @Volatile var coreScale: Float = 1f

    // ---------------- kamera: kamera TETAP, puzzle diputar lewat quaternion ----------------
    // Basis kamera aktual diturunkan dari matriks tilt tetap (baseRot). Drag layar diubah menjadi
    // rotasi dunia: axis = camRight * dy + camUp * dx, lalu LEFT-MULTIPLY ke puzzleQuat.
    private val defaultQuat: Quat = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), DEFAULT_YAW)
    private val baseRot: FloatArray = Quat.fromAxisAngle(Vec3(1f, 0f, 0f), DEFAULT_PITCH).toMat4()
    private val camRight = Vec3(baseRot[0], baseRot[4], baseRot[8])
    private val camUp = Vec3(baseRot[1], baseRot[5], baseRot[9])
    private val camFront = Vec3(baseRot[2], baseRot[6], baseRot[10]) // camRight x camUp, menghadap kamera

    private val lock = Any()
    private var puzzleQuat: Quat = defaultQuat
    private var zoom = 1f // rasio jarak terhadap jarak default
    @Volatile private var minRatio = 0.2f
    @Volatile private var maxRatio = 3.8f
    private var radius = 2.6f
    private var floorR = FLOOR_HALF_SIZE
    private var boundsKey = ""
    private var tapCandidate = false
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var velX = 0f // rad/detik komponen layar horizontal
    private var velY = 0f // rad/detik komponen layar vertikal
    private var dragging = false
    private var resetting = false
    private var resetT = 0f
    private var resetFromQuat: Quat = defaultQuat
    private var resetFromZoom = 1f
    private var viewportW = 1
    private var viewportH = 1
    private val invViewProj = FloatArray(16)
    private val pickInvRot = FloatArray(16) // invers rotasi puzzle (dunia -> ruang engine), dilindungi lock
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
    private val puzzleRotM = FloatArray(16)
    private val faceColorBuf = FloatArray(48)
    private val noColors = FloatArray(48)
    private var lastFrameNs = 0L
    private var floorY = -1.6f
    private val engineModels = ArrayList<FloatArray>()
    private val worldModels = ArrayList<FloatArray>()
    private val frameKeys = ArrayList<String>()

    // ---------------- picking ----------------
    private val meshCache = ConcurrentHashMap<String, MeshData>()
    private val meshLock = Any()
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

    init {
        Matrix.setIdentityM(puzzleRotM, 0)
        Matrix.setIdentityM(pickInvRot, 0)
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
            zoom = (zoom / factor).coerceIn(minRatio, maxRatio)
        }
    }

    fun zoomIn() = zoomBy(1.18f)
    fun zoomOut() = zoomBy(1f / 1.18f)

    /** 1.0 = tampilan default; > 1 lebih dekat; < 1 lebih jauh. */
    fun getZoomRatio(): Float = synchronized(lock) { 1f / zoom }

    /** Animasi mulus kembali ke orientasi & zoom awal. */
    fun resetCamera() {
        synchronized(lock) {
            resetFromQuat = puzzleQuat
            resetFromZoom = zoom
            resetT = 0f
            resetting = true
            velX = 0f
            velY = 0f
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

    private fun ensurePool(pool: ArrayList<FloatArray>, n: Int) {
        while (pool.size < n) pool.add(FloatArray(16))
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

        // model engine + kunci mesh sekali per frame
        val n = cubies.size
        ensurePool(engineModels, n)
        ensurePool(worldModels, n)
        frameKeys.clear()
        for (i in 0 until n) {
            ContractAdapter.modelInto(cubies[i], engineModels[i])
            frameKeys.add(ContractAdapter.meshKey(cubies[i]))
        }
        updateBounds(n, dt)

        stepCamera(dt)
        val camPos = buildCameraMatrices()

        // model dunia = rotasi puzzle * model engine
        for (i in 0 until n) {
            Matrix.multiplyMM(worldModels[i], 0, puzzleRotM, 0, engineModels[i], 0)
        }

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

        // --- lantai + refleksi (lantai tetap di bawah relatif tampilan) ---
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
        Matrix.setIdentityM(tmpM, 0)
        val s = coreScale
        Matrix.scaleM(tmpM, 0, s, s, s)
        Matrix.multiplyMM(modelM, 0, puzzleRotM, 0, tmpM, 0)
        if (mirror) {
            System.arraycopy(modelM, 0, tmpM, 0, 16)
            Matrix.multiplyMM(modelM, 0, mirrorM, 0, tmpM, 0)
        }
        drawMesh(prog, BevelMeshBuilder.KEY_INNER_CORE, modelM, FinishParams.PLASTIC, noColors)
    }

    private fun viewDepth(m: FloatArray): Float =
        viewM[2] * m[12] + viewM[6] * m[13] + viewM[10] * m[14] + viewM[14]

    private fun drawCubies(prog: PbrShaderProgram, cubies: List<CubieRenderData>, wantGlass: Boolean, mirror: Boolean) {
        if (cubies.isEmpty()) return
        val fin = FinishParams.fromName(ContractAdapter.finishName(cubies[0]))
        if (fin.isGlass != wantGlass) return
        val order = ArrayList<Int>(cubies.size)
        for (i in cubies.indices) order.add(i)
        if (wantGlass && !mirror) order.sortBy { viewDepth(worldModels[it]) } // jauh -> dekat
        for (i in order) {
            val src = worldModels[i]
            if (mirror) Matrix.multiplyMM(modelM, 0, mirrorM, 0, src, 0)
            else System.arraycopy(src, 0, modelM, 0, 16)
            fillFaceColors(cubies[i], faceColorBuf)
            drawMesh(prog, frameKeys[i], modelM, fin, faceColorBuf)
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

    /** Membangun mesh dengan routing customMeshKey (SMOD_ / MEGA_) sebelum jalur bevel normal. */
    private fun buildMesh(key: String): MeshData {
        if (key.startsWith("SMOD_")) {
            return ShapeModMeshHelper.buildIfSupported(key) ?: BevelMeshBuilder.build("CUBE_BEVEL")
        }
        if (key.startsWith("MEGA_")) {
            return MegaSeriesMeshHelper.buildIfSupported(key) ?: BevelMeshBuilder.build("CUBE_BEVEL")
        }
        return BevelMeshBuilder.build(key)
    }

    /** Thread-safe: double-checked lock agar mesh tidak pernah dibangun ganda secara paralel. */
    private fun meshFor(key: String): MeshData {
        val hit = meshCache[key]
        if (hit != null) return hit
        synchronized(meshLock) {
            val again = meshCache[key]
            if (again != null) return again
            val built = buildMesh(key)
            meshCache[key] = built
            return built
        }
    }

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

    /**
     * Radius bola pembatas aktual (bola pembatas per-mesh yang ditransformasi), dihitung tiap frame secara murah.
     * Berubah dinamis saat bentuk berubah (Mirror Blocks, Ghost Cube, Square-1 setelah diacak) dan dihaluskan.
     */
    private fun computeRadius(n: Int): Float {
        var r = 0f
        for (i in 0 until n) {
            val mesh = meshFor(frameKeys[i])
            val mn = mesh.boundsMin
            val mx = mesh.boundsMax
            val cx = (mn[0] + mx[0]) * 0.5f
            val cy = (mn[1] + mx[1]) * 0.5f
            val cz = (mn[2] + mx[2]) * 0.5f
            val hx = (mx[0] - mn[0]) * 0.5f
            val hy = (mx[1] - mn[1]) * 0.5f
            val hz = (mx[2] - mn[2]) * 0.5f
            val rad = sqrt(hx * hx + hy * hy + hz * hz)
            val m = engineModels[i]
            val wx = m[0] * cx + m[4] * cy + m[8] * cz + m[12]
            val wy = m[1] * cx + m[5] * cy + m[9] * cz + m[13]
            val wz = m[2] * cx + m[6] * cy + m[10] * cz + m[14]
            val sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
            val sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
            val sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
            val s = max(sx, max(sy, sz))
            r = max(r, sqrt(wx * wx + wy * wy + wz * wz) + rad * s)
        }
        return r
    }

    private fun updateBounds(n: Int, dt: Float) {
        if (n == 0) return
        val target = computeRadius(n)
        if (target < 1e-3f) return
        val key = ContractAdapter.puzzleName + ":" + n
        if (key != boundsKey) {
            // puzzle berganti: snap langsung & kembalikan zoom
            radius = target
            if (boundsKey.isNotEmpty()) synchronized(lock) { zoom = 1f; resetting = false }
            boundsKey = key
        } else if (abs(target - radius) > radius * 0.002f) {
            radius += (target - radius) * min(1f, dt * RADIUS_SMOOTH_RATE)
        }
        floorY = -(radius * 0.9f + 0.1f)
        floorR = max(FLOOR_HALF_SIZE, radius * 2.9f)
    }

    // =====================================================================
    // Kamera 360° Trackball Quaternion (tanpa Euler, tanpa horizon-lock)
    // =====================================================================

    /**
     * Terapkan drag layar (dxRad, dyRad; dx>0 kanan, dy>0 bawah) sebagai rotasi dunia di sekitar
     * sumbu basis kamera aktual. LEFT-MULTIPLY. Harus dipanggil di dalam synchronized(lock).
     */
    private fun applyScreenRotation(dxRad: Float, dyRad: Float) {
        val ang = hypot(dxRad, dyRad)
        if (ang < 1e-7f) return
        val axis = camRight * dyRad + camUp * dxRad
        puzzleQuat = (Quat.fromAxisAngle(axis, ang) * puzzleQuat).normalized()
    }

    /** Putar di sekitar sumbu depan kamera (camRight x camUp). Panggil di dalam synchronized(lock). */
    private fun applyRoll(angleRad: Float) {
        if (abs(angleRad) < 1e-7f) return
        puzzleQuat = (Quat.fromAxisAngle(camFront, angleRad) * puzzleQuat).normalized()
    }

    private fun stepCamera(dt: Float) {
        synchronized(lock) {
            if (resetting) {
                resetT += dt / RESET_DURATION_SEC
                val t = min(resetT, 1f)
                val e = t * t * (3f - 2f * t)
                puzzleQuat = resetFromQuat.slerp(defaultQuat, e)
                zoom = resetFromZoom + (1f - resetFromZoom) * e
                velX = 0f; velY = 0f
                if (t >= 1f) {
                    puzzleQuat = defaultQuat
                    zoom = 1f
                    resetting = false
                }
            } else if (!dragging) {
                val speed = hypot(velX, velY)
                if (speed > 0.015f) {
                    applyScreenRotation(velX * dt, velY * dt)
                    val decay = exp(-INERTIA_DAMPING * dt)
                    velX *= decay
                    velY *= decay
                } else {
                    velX = 0f; velY = 0f
                }
            }
        }
    }

    /** Framing dari PuzzleCatalog (CameraFramingSpec), diskalakan ke radius aktual. */
    private fun currentFraming(): CameraFramingSpec {
        val base: CameraFramingSpec? = try {
            ContractAdapter.puzzleType?.let { PuzzleCatalog.getCameraFraming(it) }
        } catch (_: Throwable) {
            null
        }
        return if (base != null && base.boundingRadius > 1e-3f) base.scaledBy(radius / base.boundingRadius)
        else CameraFramingSpec(radius, 2.6f, 1.25f, 5.0f)
    }

    /** Membangun view/proj/viewProj, menyimpan invers untuk raycast; mengembalikan posisi kamera dunia. */
    private fun buildCameraMatrices(): FloatArray {
        val q: Quat
        val zm: Float
        val w: Int
        val h: Int
        val framing = currentFraming()
        synchronized(lock) {
            q = puzzleQuat
            w = viewportW; h = viewportH
            val aspect = w.toFloat() / h.toFloat()
            val half = atan(tan(Math.toRadians(FOV_Y_DEG * 0.5).toFloat()) * min(1f, aspect))
            val fit = radius / sin(half) * 1.15f
            val def = max(framing.defaultDistance, fit)
            minRatio = framing.minDistance / def
            maxRatio = max(framing.maxDistance / def, minRatio + 0.1f)
            zoom = zoom.coerceIn(minRatio, maxRatio)
            zm = def * zoom
        }
        val rot = q.toMat4()
        System.arraycopy(rot, 0, puzzleRotM, 0, 16)
        val inv = q.conjugate().toMat4()

        Matrix.setIdentityM(tmpM, 0)
        Matrix.translateM(tmpM, 0, 0f, 0f, -zm)
        Matrix.multiplyMM(viewM, 0, tmpM, 0, baseRot, 0)
        Matrix.perspectiveM(projM, 0, FOV_Y_DEG, w.toFloat() / h.toFloat(), 0.2f, max(120f, zm + floorR + radius))
        Matrix.multiplyMM(vpM, 0, projM, 0, viewM, 0)
        synchronized(lock) {
            hasMatrices = Matrix.invertM(invViewProj, 0, vpM, 0)
            System.arraycopy(inv, 0, pickInvRot, 0, 16)
        }
        return floatArrayOf(zm * baseRot[2], zm * baseRot[6], zm * baseRot[10])
    }

    // =====================================================================
    // Raycasting (semua dalam ruang engine: invers puzzleQuat diterapkan pada ray dunia)
    // =====================================================================

    private fun screenRay(px: Float, py: Float, o: FloatArray, d: FloatArray): Boolean {
        val inv = FloatArray(16)
        val invRot = FloatArray(16)
        var w = 1
        var h = 1
        synchronized(lock) {
            if (!hasMatrices) return false
            System.arraycopy(invViewProj, 0, inv, 0, 16)
            System.arraycopy(pickInvRot, 0, invRot, 0, 16)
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
        // dunia -> ruang engine
        val oe = FloatArray(4)
        val de = FloatArray(4)
        Matrix.multiplyMV(oe, 0, invRot, 0, floatArrayOf(n4[0], n4[1], n4[2], 1f), 0)
        Matrix.multiplyMV(de, 0, invRot, 0, floatArrayOf(dx / l, dy / l, dz / l, 0f), 0)
        o[0] = oe[0]; o[1] = oe[1]; o[2] = oe[2]
        d[0] = de[0]; d[1] = de[1]; d[2] = de[2]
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

    /** Pre-cek bola pembatas (ruang engine) sebelum invers matriks & uji segitiga. */
    private fun raySphereHit(o: FloatArray, d: FloatArray, m: FloatArray, mesh: MeshData, bestT: Float): Boolean {
        val mn = mesh.boundsMin
        val mx = mesh.boundsMax
        val cx = (mn[0] + mx[0]) * 0.5f
        val cy = (mn[1] + mx[1]) * 0.5f
        val cz = (mn[2] + mx[2]) * 0.5f
        val hx = (mx[0] - mn[0]) * 0.5f
        val hy = (mx[1] - mn[1]) * 0.5f
        val hz = (mx[2] - mn[2]) * 0.5f
        val sx = sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2])
        val sy = sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6])
        val sz = sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
        val r = sqrt(hx * hx + hy * hy + hz * hz) * max(sx, max(sy, sz)) + 1e-3f
        val wx = m[0] * cx + m[4] * cy + m[8] * cz + m[12]
        val wy = m[1] * cx + m[5] * cy + m[9] * cz + m[13]
        val wz = m[2] * cx + m[6] * cy + m[10] * cz + m[14]
        val ocx = wx - o[0]; val ocy = wy - o[1]; val ocz = wz - o[2]
        val tca = ocx * d[0] + ocy * d[1] + ocz * d[2]
        if (tca + r < 0f) return false
        val d2 = ocx * ocx + ocy * ocy + ocz * ocz - tca * tca
        val r2 = r * r
        if (d2 > r2) return false
        val entry = tca - sqrt(max(r2 - d2, 0f))
        return entry <= bestT
    }

    /** Uji slab AABB di ruang lokal mesh; parameter t sama dengan ray dunia/engine. */
    private fun rayAabbHit(lo: FloatArray, ld: FloatArray, mn: FloatArray, mx: FloatArray, bestT: Float): Boolean {
        val pad = 1e-3f
        var tMin = 0f
        var tMax = bestT
        for (i in 0 until 3) {
            val lowB = mn[i] - pad
            val highB = mx[i] + pad
            if (abs(ld[i]) < 1e-9f) {
                if (lo[i] < lowB || lo[i] > highB) return false
            } else {
                var t1 = (lowB - lo[i]) / ld[i]
                var t2 = (highB - lo[i]) / ld[i]
                if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
                if (t1 > tMin) tMin = t1
                if (t2 < tMax) tMax = t2
                if (tMin > tMax) return false
            }
        }
        return true
    }

    private fun pickAt(px: Float, py: Float): PickHit? {
        val o = FloatArray(3)
        val d = FloatArray(3)
        if (!screenRay(px, py, o, d)) return null
        var bestT = Float.MAX_VALUE
        var best: PickHit? = null
        val inv = FloatArray(16)
        val nTri = FloatArray(3)
        val lo = FloatArray(4)
        val ld = FloatArray(4)
        val o4 = floatArrayOf(o[0], o[1], o[2], 1f)
        val d4 = floatArrayOf(d[0], d[1], d[2], 0f)
        for (c in pickList) {
            val key = ContractAdapter.meshKey(c)
            if (key == BevelMeshBuilder.KEY_INNER_CORE) continue
            val mesh = meshFor(key)
            val model = ContractAdapter.model(c)
            if (!raySphereHit(o, d, model, mesh, bestT)) continue
            if (!Matrix.invertM(inv, 0, model, 0)) continue
            Matrix.multiplyMV(lo, 0, inv, 0, o4, 0)
            Matrix.multiplyMV(ld, 0, inv, 0, d4, 0)
            if (!rayAabbHit(lo, ld, mesh.boundsMin, mesh.boundsMax, bestT)) continue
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

    private fun sensitivity(): Float = synchronized(lock) { PIF / min(viewportW, viewportH).toFloat() }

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
            // fallback: vektor geser layar pada basis kamera, dibawa ke ruang engine lewat invers puzzleQuat
            val invRot = FloatArray(16)
            synchronized(lock) { System.arraycopy(pickInvRot, 0, invRot, 0, 16) }
            val sdx = x - downX
            val sdy = y - downY
            val wxv = camRight.x * sdx - camUp.x * sdy
            val wyv = camRight.y * sdx - camUp.y * sdy
            val wzv = camRight.z * sdx - camUp.z * sdy
            val e4 = FloatArray(4)
            Matrix.multiplyMV(e4, 0, invRot, 0, floatArrayOf(wxv, wyv, wzv, 0f), 0)
            var fx = e4[0]; var fy = e4[1]; var fz = e4[2]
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
                    velX = 0f; velY = 0f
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
                    touchMode = TouchMode.TWO_FINGER
                    pinchLastDist = pointerDistance(event)
                    pinchLastAngle = pointerAngle(event)
                    pinchLastMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    pinchLastMidY = (event.getY(0) + event.getY(1)) * 0.5f
                    lastMoveTime = event.eventTime
                    synchronized(lock) {
                        velX = 0f; velY = 0f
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
                        val dtSec = max((event.eventTime - lastMoveTime) / 1000f, 0.001f)
                        val sens = sensitivity()
                        val dxRad = (event.x - lastX) * sens
                        val dyRad = (event.y - lastY) * sens
                        synchronized(lock) {
                            applyScreenRotation(dxRad, dyRad)
                            velX = (velX * 0.45f + 0.55f * (dxRad / dtSec)).coerceIn(-MAX_ANG_VEL, MAX_ANG_VEL)
                            velY = (velY * 0.45f + 0.55f * (dyRad / dtSec)).coerceIn(-MAX_ANG_VEL, MAX_ANG_VEL)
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
                            val sens = sensitivity()

                            synchronized(lock) {
                                // 1. Zoom cubit halus
                                if (pinchLastDist > 1f && dist > 1f) {
                                    zoom = (zoom * pinchLastDist / dist).coerceIn(minRatio, maxRatio)
                                }
                                // 2. Twist 2-jari = roll di sumbu depan kamera (searah putaran jari di layar)
                                applyRoll(-dTwist)
                                // 3. Geser titik tengah = orbit trackball 360°
                                applyScreenRotation(dMidX * sens * 1.15f, dMidY * sens * 1.15f)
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
                    synchronized(lock) { velX = 0f; velY = 0f }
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
                        velX = 0f; velY = 0f
                    }
                }
                touchMode = TouchMode.NONE
            }
        }
        return true
    }
}
