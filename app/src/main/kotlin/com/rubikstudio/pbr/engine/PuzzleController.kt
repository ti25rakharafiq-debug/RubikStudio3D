package com.rubikstudio.pbr.engine

import com.rubikstudio.pbr.core.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

enum class SpeedrunState { IDLE, INSPECTING, READY, RUNNING, STOPPED }

private fun createEngines(type: PuzzleType): Pair<PuzzleEngine, EngineExtras> = when (type) {
    PuzzleType.PYRAMINX, PuzzleType.MASTERMORPHIX, PuzzleType.SKEWB, PuzzleType.MEGAMINX -> {
        val e = PolyhedralPuzzleEngine(type)
        Pair(e, e)
    }
    else -> {
        val e = CubicPuzzleEngine(type)
        Pair(e, e)
    }
}

/**
 * Pengelola utama status permainan (dipakai Renderer, UI HUD, dan MainActivity).
 * Panggil [update] tiap frame, lalu gambar dengan [buildRenderList].
 * Semua gerakan berjalan lewat antrean + animasi; status engine berubah saat animasi selesai.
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

    // ------------------------------ State publik ------------------------------

    var currentPuzzleType: PuzzleType = initialType
        private set
    var currentFinish: FinishMaterial = CoreBridge.defaultFinish()
        private set
    var controlMode: ControlMode = CoreBridge.defaultControlMode()
        private set

    val moveQueue: ArrayDeque<MoveCommand> = ArrayDeque()
    val undoStack: ArrayDeque<MoveCommand> = ArrayDeque()
    val redoStack: ArrayDeque<MoveCommand> = ArrayDeque()

    var activeMove: MoveCommand? = null
        private set
    /** Progres linear 0..1 gerakan aktif. Sudut render memakai kurva ease-out + overshoot (lihat [animAngleRad]). */
    var animProgress: Float = 0f
        private set
    var isSolved: Boolean = true
        private set
    var moveCount: Int = 0
        private set

    /** Bila true, setelah scramble ada inspeksi 15 detik (gaya WCA) sebelum timer berjalan. */
    var inspectionEnabled: Boolean = false
    var speedrunState: SpeedrunState = SpeedrunState.IDLE
        private set
    var inspectionRemainingSec: Float = 0f
        private set

    val elapsedMs: Long
        get() = (elapsedSec * 1000.0).toLong()
    val canUndo: Boolean
        get() = undoStack.isNotEmpty()
    val canRedo: Boolean
        get() = redoStack.isNotEmpty()
    val isAnimating: Boolean
        get() = activeMove != null

    var onSliceSnapped: ((MoveCommand) -> Unit)? = null
    var onPuzzleSolved: ((PuzzleType, Long, Int) -> Unit)? = null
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
    private var elapsedSec: Double = 0.0
    private var scrambled: Boolean = false

    /** Sudut render gerakan aktif (rad): cubic-out dengan sedikit overshoot "magnetic snap" di ujung. */
    val animAngleRad: Float
        get() {
            if (activeMove == null) return 0f
            val t = animProgress.coerceIn(0f, 1f)
            val u = t - 1f
            val f = 1f + 1.8f * u * u * u + 0.8f * u * u
            return f * activeTotalAngle
        }

    // ------------------------------ Pemilihan ------------------------------

    fun selectPuzzle(type: PuzzleType) {
        engines = createEngines(type)
        currentPuzzleType = type
        clearRuntimeState()
    }

    fun selectFinish(finish: FinishMaterial) {
        currentFinish = finish
    }

    fun setControlMode(mode: ControlMode) {
        controlMode = mode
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
        enqueueInternal(move, KIND_USER)
    }

    /** Mengantre gerakan berdasarkan label ("R", "U'", "Rw", "2R", ...). Mengembalikan false bila label tidak valid. */
    fun enqueueMoveByLabel(label: String): Boolean {
        val mv = extras.moveFromLabel(label) ?: return false
        return enqueueInternal(mv, KIND_USER)
    }

    fun getAvailableMoves(): List<MoveCommand> = engine.getAvailableMoves()

    /** Kebalikan gerakan dibangun oleh engine puzzle aktif agar sumbu putar & flag wide-nya tepat. */
    private fun inverseOf(move: MoveCommand): MoveCommand {
        val label = MoveLabels.invertLabel(CoreBridge.labelOf(move))
        return extras.moveFromLabel(label) ?: CoreBridge.move(label)
    }

    /**
     * Menangani swipe di permukaan. Mengembalikan true bila gerakan berhasil diantre.
     * Swipe diabaikan (false) bila antrean sudah menumpuk agar gerakan tetap sesuai tampilan.
     */
    fun handleSurfaceSwipe(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): Boolean {
        if (moveQueue.size >= 2) return false
        val mv = engine.resolveSwipeMove(cubieId, faceNormal, worldSwipeDir)
        if (mv == null) {
            onInvalidSwipe?.invoke()
            return false
        }
        return enqueueInternal(mv, KIND_USER)
    }

    // ------------------------------ Acak / undo / redo / petunjuk ------------------------------

    /** Jumlah langkah acak yang memadai untuk tiap puzzle (dipakai saat steps <= 0). */
    fun recommendedScrambleSteps(type: PuzzleType = currentPuzzleType): Int = when (type) {
        PuzzleType.CUBE_2X2 -> 14
        PuzzleType.CUBE_3X3, PuzzleType.MIRROR_3X3, PuzzleType.WINDMILL_3X3, PuzzleType.SPHERE_3X3 -> 25
        PuzzleType.CUBE_4X4 -> 40
        PuzzleType.CUBE_5X5 -> 50
        PuzzleType.CUBE_6X6 -> 60
        PuzzleType.PYRAMINX, PuzzleType.SKEWB -> 18
        PuzzleType.MASTERMORPHIX -> 20
        PuzzleType.MEGAMINX -> 50
    }

    /** [steps] <= 0 (bawaan) = jumlah otomatis sesuai puzzle; nilai positif dipakai apa adanya (1..200). */
    fun scramble(steps: Int = 0) {
        if (activeMove != null) finishActive()
        moveQueue.clear()
        queueKinds.clear()
        val pool = extras.scrambleMoves()
        if (pool.isEmpty()) return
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
        if (activeMove != null || moveQueue.isNotEmpty()) return
        if (undoStack.isEmpty()) return
        val original = undoStack.removeLast()
        redoStack.addLast(original)
        enqueueInternal(inverseOf(original), KIND_UNDO)
    }

    fun redo() {
        if (activeMove != null || moveQueue.isNotEmpty()) return
        if (redoStack.isEmpty()) return
        enqueueInternal(redoStack.removeLast(), KIND_REDO)
    }

    fun resetSolved() {
        engine.reset()
        clearRuntimeState()
    }

    /** Petunjuk cerdas: membalik 1 langkah terakhir dari riwayat acakan/gerakan menuju solusi. */
    fun triggerHintStep() {
        if (activeMove != null || moveQueue.isNotEmpty()) return
        if (history.isEmpty()) return
        val last = history.last()
        enqueueInternal(inverseOf(last), KIND_HINT)
    }

    // ------------------------------ Loop pembaruan ------------------------------

    fun update(deltaSec: Float) {
        if (!(deltaSec > 0f)) return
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

        onSliceSnapped?.invoke(mv)

        val solved = engine.checkSolved()
        isSolved = solved
        if (kind != KIND_SCRAMBLE && solved) {
            val wasScrambled = scrambled
            scrambled = false
            history.clear()
            if (wasScrambled) {
                val wasRunning = speedrunState == SpeedrunState.RUNNING
                val finalMs = elapsedMs
                speedrunState = if (wasRunning) SpeedrunState.STOPPED else SpeedrunState.IDLE
                if (kind == KIND_USER || kind == KIND_REDO) {
                    onPuzzleSolved?.invoke(currentPuzzleType, if (wasRunning) finalMs else 0L, moveCount)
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

    fun buildRenderList(): List<CubieRenderData> = engine.buildRenderList(activeMove, animAngleRad)

    fun getSnapshot(): PuzzleStateSnapshot = CoreBridge.snapshot(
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

    // ------------------------------ Simpan / muat ------------------------------

    private fun labelsOf(d: ArrayDeque<MoveCommand>): String =
        d.joinToString(",") { CoreBridge.labelOf(it) }

    fun exportSaveData(): String {
        // Selesaikan gerakan berjalan agar status engine konsisten dengan riwayat.
        if (activeMove != null) finishActive()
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
        return sb.toString()
    }

    /** Memuat data simpanan. Mengembalikan false (tanpa mengubah apa pun) bila data tidak valid. */
    fun importSaveData(data: String): Boolean {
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
