package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class SpeedrunState { IDLE, INSPECTING, READY, RUNNING, STOPPED }

/** Cadangan EngineExtras bila engine baru hanya mengimplementasikan PuzzleEngine. */
private class FallbackExtras(private val engine: PuzzleEngine) : EngineExtras {
    override fun scrambleMoves(): List<MoveCommand> = engine.getAvailableMoves()

    override fun moveFromLabel(label: String): MoveCommand? {
        val moves = engine.getAvailableMoves()
        val direct = moves.firstOrNull { it.label == label }
        if (direct != null) return direct
        val base = MoveLabels.invertLabel(label)
        val opposite = moves.firstOrNull { it.label == base }
        return opposite?.inverse()
    }

    override fun totalAngleRad(move: MoveCommand): Float = move.angleRad

    override fun turnsOf(move: MoveCommand): Int = if (move.label.endsWith("2")) 2 else 1
}

private fun extrasOf(engine: PuzzleEngine): EngineExtras =
    (engine as? EngineExtras) ?: FallbackExtras(engine)

private fun createEngines(type: PuzzleType): Pair<PuzzleEngine, EngineExtras> {
    val engine: PuzzleEngine = when (type) {
        PuzzleType.PYRAMINX, PuzzleType.MASTERMORPHIX, PuzzleType.SKEWB, PuzzleType.MEGAMINX ->
            PolyhedralPuzzleEngine(type)
        PuzzleType.PUZZLE_1X1, PuzzleType.PUZZLE_2X2X1, PuzzleType.PUZZLE_7X7 ->
            ExtCubicPuzzleEngine(type)
        PuzzleType.IVY_CUBE, PuzzleType.REDI_CUBE, PuzzleType.FISHER_CUBE, PuzzleType.GHOST_CUBE ->
            CornerTurnAndShapeModEngine(type)
        PuzzleType.SQUARE_1, PuzzleType.GIGAMINX, PuzzleType.PETAMINX ->
            SquareOneAndGigaPetaEngine(type)
        else -> CubicPuzzleEngine(type)
    }
    return Pair(engine, extrasOf(engine))
}

/**
 * Pengelola utama status permainan (dipakai Renderer, UI HUD, dan MainActivity).
 * Panggil [update] tiap frame, lalu gambar dengan [buildRenderList].
 *
 * Thread-safe: seluruh state, antrean, dan engine aktif dilindungi satu [ReentrantLock]
 * (UI thread <-> GL thread). Callback (onSliceSnapped, onPuzzleSolved, onInvalidSwipe) dijalankan
 * SETELAH lock dilepas agar tidak terjadi deadlock.
 * moveQueue/undoStack/redoStack tetap public untuk kompatibilitas, tetapi hanya boleh DIBACA di luar controller.
 */
class PuzzleController(initialType: PuzzleType = PuzzleType.CUBE_3X3) {

    companion object {
        const val BASE_MOVE_DURATION_SEC = 0.14f
        const val INSPECTION_SECONDS = 15f
        private const val MAX_QUEUE = 160
        private const val SCRAMBLE_SPEED = 3.2f
        private const val KIND_USER = 0
        private const val KIND_SCRAMBLE = 1
        private const val KIND_UNDO = 2
        private const val KIND_REDO = 3
        private const val KIND_HINT = 4
        private const val SAVE_HEADER = "RUBIKSAVE/1"
    }

    // ------------------------------ Lock & event ------------------------------

    private val lock = ReentrantLock()
    private val pendingEvents: ArrayDeque<() -> Unit> = ArrayDeque()

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        val result = try {
            block()
        } finally {
            lock.unlock()
        }
        if (!lock.isHeldByCurrentThread) flushEvents()
        return result
    }

    private fun postEvent(ev: () -> Unit) {
        pendingEvents.addLast(ev)
    }

    private fun pollEvent(): (() -> Unit)? {
        lock.lock()
        try {
            return if (pendingEvents.isEmpty()) null else pendingEvents.removeFirst()
        } finally {
            lock.unlock()
        }
    }

    private fun flushEvents() {
        while (true) {
            val ev = pollEvent() ?: return
            try {
                ev()
            } catch (_: Throwable) {
            }
        }
    }

    // ------------------------------ State publik ------------------------------

    @Volatile
    var currentPuzzleType: PuzzleType = initialType
        private set
    @Volatile
    var currentFinish: FinishMaterial = CoreBridge.defaultFinish()
        private set
    @Volatile
    var controlMode: ControlMode = CoreBridge.defaultControlMode()
        private set

    val moveQueue: ArrayDeque<MoveCommand> = ArrayDeque()
    val undoStack: ArrayDeque<MoveCommand> = ArrayDeque()
    val redoStack: ArrayDeque<MoveCommand> = ArrayDeque()

    @Volatile
    var activeMove: MoveCommand? = null
        private set
    /** Progres linear 0..1 gerakan aktif. Sudut render memakai kurva ease-out + overshoot (lihat [animAngleRad]). */
    @Volatile
    var animProgress: Float = 0f
        private set
    @Volatile
    var isSolved: Boolean = true
        private set
    @Volatile
    var moveCount: Int = 0
        private set

    /** Bila true, setelah scramble ada inspeksi 15 detik (gaya WCA) sebelum timer berjalan. */
    @Volatile
    var inspectionEnabled: Boolean = false
    @Volatile
    var speedrunState: SpeedrunState = SpeedrunState.IDLE
        private set
    @Volatile
    var inspectionRemainingSec: Float = 0f
        private set

    val elapsedMs: Long
        get() = locked { (elapsedSec * 1000.0).toLong() }
    val canUndo: Boolean
        get() = locked { undoStack.isNotEmpty() }
    val canRedo: Boolean
        get() = locked { redoStack.isNotEmpty() }
    val isAnimating: Boolean
        get() = activeMove != null

    @Volatile
    var onSliceSnapped: ((MoveCommand) -> Unit)? = null
    @Volatile
    var onPuzzleSolved: ((PuzzleType, Long, Int) -> Unit)? = null
    @Volatile
    var onInvalidSwipe: (() -> Unit)? = null

    // ------------------------------ State internal ------------------------------

    private var engines: Pair<PuzzleEngine, EngineExtras> = createEngines(initialType)
    private val engine: PuzzleEngine
        get() = engines.first
    private val extras: EngineExtras
        get() = engines.second

    private val queueKinds: ArrayDeque<Int> = ArrayDeque()
    /** Riwayat gerakan sejak kondisi selesai terakhir (acakan + gerakan pemain); sumber petunjuk. */
    private val history: ArrayDeque<MoveCommand> = ArrayDeque()

    private var activeKind: Int = KIND_USER
    private var activeDuration: Float = BASE_MOVE_DURATION_SEC
    private var activeTotalAngle: Float = 0f
    @Volatile
    private var elapsedSec: Double = 0.0
    private var scrambled: Boolean = false

    /** Sudut render gerakan aktif (rad): cubic-out dengan sedikit overshoot "magnetic snap" di ujung. */
    val animAngleRad: Float
        get() = locked {
            if (activeMove == null) {
                0f
            } else {
                val t = animProgress.coerceIn(0f, 1f)
                val u = t - 1f
                val f = 1f + 1.8f * u * u * u + 0.8f * u * u
                f * activeTotalAngle
            }
        }

    // ------------------------------ Pemilihan ------------------------------

    fun selectPuzzle(type: PuzzleType) {
        locked {
            engines = createEngines(type)
            currentPuzzleType = type
            clearRuntimeState()
        }
    }

    fun selectFinish(finish: FinishMaterial) {
        locked { currentFinish = finish }
    }

    fun setControlMode(mode: ControlMode) {
        locked { controlMode = mode }
    }

    private fun clearRuntimeState() {
        moveQueue.clear()
        queueKinds.clear()
        undoStack.clear()
        redoStack.clear()
        history.clear()
        activeMove = null
        animProgress = 0f
        isSolved = engine.checkSolved()
        scrambled = false
        moveCount = 0
        speedrunState = SpeedrunState.IDLE
        elapsedSec = 0.0
        inspectionRemainingSec = 0f
    }

    // ------------------------------ Antrean gerakan ------------------------------

    private fun enqueueInternal(move: MoveCommand, kind: Int): Boolean {
        if (moveQueue.size >= MAX_QUEUE) return false
        moveQueue.addLast(move)
        queueKinds.addLast(kind)
        return true
    }

    fun enqueueMove(move: MoveCommand) {
        locked { enqueueInternal(move, KIND_USER) }
    }

    /** Mengantre gerakan berdasarkan label ("R", "U'", "Rw", "2R", ...). Mengembalikan false bila label tidak valid. */
    fun enqueueMoveByLabel(label: String): Boolean = locked {
        val mv = extras.moveFromLabel(label)
        if (mv == null) false else enqueueInternal(mv, KIND_USER)
    }

    fun getAvailableMoves(): List<MoveCommand> = locked { engine.getAvailableMoves() }

    /** Kebalikan gerakan dibangun oleh engine puzzle aktif agar sumbu putar & flag wide-nya tepat. */
    private fun inverseOf(move: MoveCommand): MoveCommand {
        val label = MoveLabels.invertLabel(CoreBridge.labelOf(move))
        return extras.moveFromLabel(label) ?: CoreBridge.move(label)
    }

    /**
     * Menangani swipe di permukaan. Mengembalikan true bila gerakan berhasil diantre.
     * Swipe diabaikan (false) bila antrean sudah menumpuk agar gerakan tetap sesuai tampilan.
     */
    fun handleSurfaceSwipe(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): Boolean = locked {
        if (moveQueue.size >= 2) {
            false
        } else {
            val mv = engine.resolveSwipeMove(cubieId, faceNormal, worldSwipeDir)
            if (mv == null) {
                val cb = onInvalidSwipe
                if (cb != null) postEvent { cb() }
                false
            } else {
                enqueueInternal(mv, KIND_USER)
            }
        }
    }

    // ------------------------------ Acak / undo / redo / petunjuk ------------------------------

    /** Jumlah langkah acak yang memadai untuk tiap puzzle (dipakai saat steps <= 0). Sumber: [PuzzleCatalog]. */
    fun recommendedScrambleSteps(type: PuzzleType = currentPuzzleType): Int =
        PuzzleCatalog.recommendedScrambleSteps(type)

    /** [steps] <= 0 (bawaan) = jumlah otomatis sesuai puzzle; nilai positif dipakai apa adanya (1..200). */
    fun scramble(steps: Int = 0) {
        locked { scrambleLocked(steps) }
    }

    private fun scrambleLocked(steps: Int) {
        val pool = extras.scrambleMoves()
        if (pool.isEmpty()) return
        // Buang animasi/antrean berjalan, kosongkan riwayat, dan kembalikan puzzle ke kondisi solved
        // sebelum mengacak, agar Hint tidak menumpuk saat Acak ditekan berulang kali.
        activeMove = null
        animProgress = 0f
        moveQueue.clear()
        queueKinds.clear()
        history.clear()
        engine.reset()

        val count = (if (steps <= 0) recommendedScrambleSteps() else steps).coerceIn(1, 200)
        var prevKey: String? = null
        for (i in 0 until count) {
            var pick = pool[Random.nextInt(pool.size)]
            var tries = 0
            while (tries < 24 && MoveLabels.familyKey(CoreBridge.labelOf(pick)) == prevKey) {
                pick = pool[Random.nextInt(pool.size)]
                tries++
            }
            prevKey = MoveLabels.familyKey(CoreBridge.labelOf(pick))
            enqueueInternal(pick, KIND_SCRAMBLE)
        }
        scrambled = true
        isSolved = false
        undoStack.clear()
        redoStack.clear()
        moveCount = 0
        speedrunState = SpeedrunState.IDLE
        elapsedSec = 0.0
        inspectionRemainingSec = 0f
    }

    fun undo() {
        locked {
            if (activeMove == null && moveQueue.isEmpty() && undoStack.isNotEmpty()) {
                val original = undoStack.removeLast()
                redoStack.addLast(original)
                enqueueInternal(inverseOf(original), KIND_UNDO)
            }
        }
    }

    fun redo() {
        locked {
            if (activeMove == null && moveQueue.isEmpty() && redoStack.isNotEmpty()) {
                enqueueInternal(redoStack.removeLast(), KIND_REDO)
            }
        }
    }

    fun resetSolved() {
        locked {
            engine.reset()
            clearRuntimeState()
        }
    }

    /** Petunjuk cerdas: membalik 1 langkah terakhir dari riwayat acakan/gerakan menuju solusi. */
    fun triggerHintStep() {
        locked {
            if (activeMove == null && moveQueue.isEmpty() && history.isNotEmpty()) {
                val last = history.last()
                enqueueInternal(inverseOf(last), KIND_HINT)
            }
        }
    }

    // ------------------------------ Loop pembaruan ------------------------------

    fun update(deltaSec: Float) {
        if (!(deltaSec > 0f)) return
        locked { updateLocked(deltaSec) }
    }

    private fun updateLocked(deltaSec: Float) {
        tickTimer(deltaSec)
        var remaining = min(deltaSec, 0.1f)
        var guard = 0
        while (remaining > 0f && guard < 32) {
            guard++
            if (activeMove == null && !startNextMove()) break
            val dur = activeDuration
            val left = (1f - animProgress) * dur
            if (remaining >= left) {
                remaining -= left
                animProgress = 1f
                finishActive()
            } else {
                animProgress += remaining / dur
                remaining = 0f
            }
        }
    }

    private fun tickTimer(dt: Float) {
        when (speedrunState) {
            SpeedrunState.RUNNING -> elapsedSec += dt.toDouble()
            SpeedrunState.INSPECTING -> {
                inspectionRemainingSec -= dt
                if (inspectionRemainingSec <= 0f) {
                    inspectionRemainingSec = 0f
                    speedrunState = SpeedrunState.RUNNING
                    elapsedSec = 0.0
                }
            }
            else -> {}
        }
    }

    private fun startNextMove(): Boolean {
        if (moveQueue.isEmpty() || queueKinds.isEmpty()) return false
        val mv = moveQueue.removeFirst()
        val kind = queueKinds.removeFirst()
        activeMove = mv
        activeKind = kind
        animProgress = 0f
        activeTotalAngle = extras.totalAngleRad(mv)
        val base = BASE_MOVE_DURATION_SEC * (if (extras.turnsOf(mv) >= 2) 1.35f else 1f)
        var speed = min(4f, 1f + moveQueue.size * 0.35f)
        if (kind == KIND_SCRAMBLE) speed = max(speed, SCRAMBLE_SPEED)
        activeDuration = base / speed
        if (kind == KIND_USER || kind == KIND_REDO) {
            if (speedrunState == SpeedrunState.READY || speedrunState == SpeedrunState.INSPECTING) {
                speedrunState = SpeedrunState.RUNNING
                elapsedSec = 0.0
                inspectionRemainingSec = 0f
            }
        }
        return true
    }

    private fun finishActive() {
        val mv = activeMove ?: return
        val kind = activeKind
        engine.applyInstantMove(mv)
        activeMove = null
        animProgress = 0f

        when (kind) {
            KIND_USER -> {
                history.addLast(mv)
                undoStack.addLast(mv)
                redoStack.clear()
                moveCount++
            }
            KIND_SCRAMBLE -> history.addLast(mv)
            KIND_UNDO -> {
                if (history.isNotEmpty()) history.removeLast()
                moveCount = max(0, moveCount - 1)
            }
            KIND_REDO -> {
                history.addLast(mv)
                undoStack.addLast(mv)
                moveCount++
            }
            KIND_HINT -> {
                if (history.isNotEmpty()) {
                    val removed = history.removeLast()
                    if (undoStack.isNotEmpty() && undoStack.last() == removed) undoStack.removeLast()
                }
            }
        }

        val snapCb = onSliceSnapped
        if (snapCb != null) postEvent { snapCb(mv) }

        val solved = engine.checkSolved()
        isSolved = solved
        if (kind != KIND_SCRAMBLE && solved) {
            val wasScrambled = scrambled
            scrambled = false
            history.clear()
            if (wasScrambled) {
                val wasRunning = speedrunState == SpeedrunState.RUNNING
                val finalMs = (elapsedSec * 1000.0).toLong()
                speedrunState = if (wasRunning) SpeedrunState.STOPPED else SpeedrunState.IDLE
                if (kind == KIND_USER || kind == KIND_REDO) {
                    val solvedCb = onPuzzleSolved
                    if (solvedCb != null) {
                        val t = currentPuzzleType
                        val ms = if (wasRunning) finalMs else 0L
                        val mc = moveCount
                        postEvent { solvedCb(t, ms, mc) }
                    }
                }
            }
        }
        if (kind == KIND_SCRAMBLE && moveQueue.isEmpty()) armTimerAfterScramble()
    }

    private fun armTimerAfterScramble() {
        elapsedSec = 0.0
        if (inspectionEnabled) {
            inspectionRemainingSec = INSPECTION_SECONDS
            speedrunState = SpeedrunState.INSPECTING
        } else {
            inspectionRemainingSec = 0f
            speedrunState = SpeedrunState.READY
        }
    }

    // ------------------------------ Render & snapshot ------------------------------

    fun buildRenderList(): List<CubieRenderData> = locked {
        engine.buildRenderList(activeMove, animAngleRad)
    }

    /** Snapshot penuh (termasuk daftar cubie). Berat: jangan dipanggil tiap frame dari HUD. */
    fun getSnapshot(): PuzzleStateSnapshot = locked {
        CoreBridge.snapshot(
            currentPuzzleType,
            isSolved,
            moveCount,
            elapsedMs,
            speedrunState == SpeedrunState.INSPECTING,
            max(0f, inspectionRemainingSec),
            speedrunState == SpeedrunState.RUNNING,
            moveQueue.size + (if (activeMove != null) 1 else 0),
            undoStack.isNotEmpty(),
            redoStack.isNotEmpty(),
            activeMove != null,
            currentFinish,
            buildRenderList(),
            undoStack.lastOrNull()?.let { CoreBridge.labelOf(it) } ?: ""
        )
    }

    /** Snapshot ringan untuk HUD: TANPA buildRenderList() dan tanpa alokasi daftar cubie. */
    fun getHudSnapshot(): HudSnapshot = locked {
        val scrambling = (activeMove != null && activeKind == KIND_SCRAMBLE) ||
            (queueKinds.isNotEmpty() && queueKinds.first() == KIND_SCRAMBLE)
        HudSnapshot(
            elapsedMs = elapsedMs,
            moveCount = moveCount,
            isSolved = isSolved,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            lastMoveLabel = undoStack.lastOrNull()?.label,
            isScrambling = scrambling,
            isAnimating = activeMove != null,
            recommendedScrambleSteps = PuzzleCatalog.recommendedScrambleSteps(currentPuzzleType),
            activePuzzleType = currentPuzzleType,
            finish = currentFinish,
            isInspecting = speedrunState == SpeedrunState.INSPECTING,
            inspectionRemainingSec = ceil(max(0f, inspectionRemainingSec)).toInt()
        )
    }

    // ------------------------------ Simpan / muat ------------------------------

    private fun labelsOf(d: ArrayDeque<MoveCommand>): String =
        d.joinToString(",") { CoreBridge.labelOf(it) }

    /**
     * Read-only: tidak mengubah state aktif dan tidak menyelesaikan gerakan berjalan.
     * Gerakan yang sedang beranimasi/antre belum tercatat di engine, riwayat, maupun moveCount,
     * sehingga data yang diekspor tetap konsisten.
     */
    fun exportSaveData(): String = locked {
        val sb = StringBuilder()
        sb.append(SAVE_HEADER).append('\n')
        sb.append("type=").append(currentPuzzleType.name).append('\n')
        sb.append("finish=").append(CoreBridge.finishToken(currentFinish)).append('\n')
        sb.append("mode=").append(CoreBridge.modeToken(controlMode)).append('\n')
        sb.append("moves=").append(moveCount).append('\n')
        sb.append("elapsed=").append(elapsedMs).append('\n')
        sb.append("timer=").append(speedrunState.name).append('\n')
        sb.append("scrambled=").append(if (scrambled) 1 else 0).append('\n')
        sb.append("inspection=").append(if (inspectionEnabled) 1 else 0).append('\n')
        sb.append("state=").append(engine.serializeState()).append('\n')
        sb.append("history=").append(labelsOf(history)).append('\n')
        sb.append("undo=").append(labelsOf(undoStack)).append('\n')
        sb.append("redo=").append(labelsOf(redoStack)).append('\n')
        sb.toString()
    }

    /** Memuat data simpanan. Mengembalikan false (tanpa mengubah apa pun) bila data tidak valid. */
    fun importSaveData(data: String): Boolean = locked { importLocked(data) }

    private fun importLocked(data: String): Boolean {
        try {
            val lines = data.split('\n')
            if (lines.isEmpty() || lines[0].trim() != SAVE_HEADER) return false
            val map = HashMap<String, String>()
            for (i in 1 until lines.size) {
                val ln = lines[i].trim()
                val p = ln.indexOf('=')
                if (p > 0) map[ln.substring(0, p)] = ln.substring(p + 1)
            }
            val type = PuzzleType.valueOf(map["type"] ?: return false)
            val newEngines = createEngines(type)
            if (!newEngines.first.restoreState(map["state"] ?: return false)) return false

            fun parseLabels(key: String): List<MoveCommand> {
                val raw = map[key] ?: ""
                if (raw.isEmpty()) return emptyList()
                return raw.split(',').mapNotNull { newEngines.second.moveFromLabel(it) }
            }

            val newHistory = parseLabels("history")
            val newUndo = parseLabels("undo")
            val newRedo = parseLabels("redo")
            val timer = SpeedrunState.valueOf(map["timer"] ?: "IDLE")
            val elapsed = (map["elapsed"] ?: "0").toLong()
            val moves = (map["moves"] ?: "0").toInt()
            val scr = (map["scrambled"] ?: "0") == "1"
            val insp = (map["inspection"] ?: "0") == "1"
            val fin = map["finish"]?.let { CoreBridge.finishFromToken(it) }
            val mod = map["mode"]?.let { CoreBridge.modeFromToken(it) }

            // Semua valid: terapkan.
            engines = newEngines
            currentPuzzleType = type
            if (fin != null) currentFinish = fin
            if (mod != null) controlMode = mod
            moveQueue.clear()
            queueKinds.clear()
            activeMove = null
            animProgress = 0f
            history.clear()
            for (m in newHistory) history.addLast(m)
            undoStack.clear()
            for (m in newUndo) undoStack.addLast(m)
            redoStack.clear()
            for (m in newRedo) redoStack.addLast(m)
            moveCount = max(0, moves)
            scrambled = scr
            inspectionEnabled = insp
            elapsedSec = max(0L, elapsed).toDouble() / 1000.0
            speedrunState = if (timer == SpeedrunState.INSPECTING) SpeedrunState.READY else timer
            inspectionRemainingSec = 0f
            isSolved = engine.checkSolved()
            return true
        } catch (e: Exception) {
            return false
        }
    }
}
