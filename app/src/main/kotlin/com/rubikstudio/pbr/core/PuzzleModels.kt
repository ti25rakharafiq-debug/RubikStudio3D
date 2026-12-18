package com.rubikstudio.pbr.core

enum class ControlMode { SWIPE_360, NOTATION_KEYPAD }

/**
 * 12 warna permata kontras (mendukung kubus 6 sisi hingga Megaminx 12 sisi) + CORE_DARK
 * untuk badan/inti kubus. Komponen r, g, b berada pada rentang 0..1 (sRGB).
 */
enum class FaceColor(val argb: Int, val r: Float, val g: Float, val b: Float) {
    WHITE(0xFFF5F7FA.toInt(), 0.961f, 0.969f, 0.980f),
    YELLOW(0xFFFFD60A.toInt(), 1.000f, 0.839f, 0.039f),
    RED(0xFFE63946.toInt(), 0.902f, 0.224f, 0.275f),
    ORANGE(0xFFFF8C1A.toInt(), 1.000f, 0.549f, 0.102f),
    BLUE(0xFF1E6BFF.toInt(), 0.118f, 0.420f, 1.000f),
    GREEN(0xFF12C253.toInt(), 0.071f, 0.761f, 0.325f),
    PURPLE(0xFF9B4DFF.toInt(), 0.608f, 0.302f, 1.000f),
    PINK(0xFFFF5FA2.toInt(), 1.000f, 0.373f, 0.635f),
    CYAN(0xFF19D3E8.toInt(), 0.098f, 0.827f, 0.910f),
    LIME(0xFFB6F23A.toInt(), 0.714f, 0.949f, 0.227f),
    SILVER(0xFFC9CED6.toInt(), 0.788f, 0.808f, 0.839f),
    MAROON(0xFF8E1B3A.toInt(), 0.557f, 0.106f, 0.227f),
    CORE_DARK(0xFF14161C.toInt(), 0.078f, 0.086f, 0.110f);

    companion object {
        /** 12 warna permata (tanpa CORE_DARK), urutan tetap. */
        val GEMS: List<FaceColor> = listOf(
            WHITE, YELLOW, RED, ORANGE, BLUE, GREEN,
            PURPLE, PINK, CYAN, LIME, SILVER, MAROON
        )

        /**
         * Warna standar 6 sisi kubus, diindeks menurut [FaceOrder]:
         * +X=RED, -X=ORANGE, +Y=WHITE, -Y=YELLOW, +Z=GREEN, -Z=BLUE.
         */
        val STANDARD_CUBE: List<FaceColor> = listOf(RED, ORANGE, WHITE, YELLOW, GREEN, BLUE)
    }
}

/**
 * Konvensi indeks sisi untuk [CubieRenderData.faceColors] pada puzzle kubik (CUBIC & CUBIC_MOD):
 * indeks 0..5 = +X, -X, +Y, -Y, +Z, -Z. Sisi yang tidak terlihat (internal) berwarna [FaceColor.CORE_DARK].
 * Puzzle polyhedral mendefinisikan urutan sisinya sendiri namun tetap memakai List<FaceColor>.
 */
object FaceOrder {
    const val POS_X = 0
    const val NEG_X = 1
    const val POS_Y = 2
    const val NEG_Y = 3
    const val POS_Z = 4
    const val NEG_Z = 5
    const val COUNT = 6
}

data class MoveCommand(
    val label: String,
    val axis: Vec3,
    val layerPredicateId: Int,
    val sliceIndex: Int,
    val angleRad: Float,
    val isWide: Boolean = false
) {
    /** Gerakan kebalikan: sudut dinegasikan dan label ditukar antara X dan X' (X2 tetap X2). */
    fun inverse(): MoveCommand {
        val newLabel = when {
            label.endsWith("2") -> label
            label.endsWith("'") -> label.dropLast(1)
            else -> "$label'"
        }
        return copy(label = newLabel, angleRad = -angleRad)
    }
}

data class CubieRenderData(
    val id: Int,
    val meshKey: String,
    val position: Vec3,
    val orientation: Quat,
    val scale: Vec3,
    val faceColors: List<FaceColor>,
    val isActiveSlice: Boolean,
    /** Kunci mesh khusus (mis. "SMOD_..." / "MEGA_..."); null = pakai [meshKey]. */
    val customMeshKey: String? = null
)

data class ActiveTurnAnim(
    val axis: Vec3,
    val angleRad: Float,
    val progress: Float
)

data class PuzzleStateSnapshot(
    val puzzleType: PuzzleType,
    val finish: FinishMaterial,
    val cubies: List<CubieRenderData>,
    val activeTurn: ActiveTurnAnim?,
    val moveCount: Int,
    val isSolved: Boolean,
    val elapsedMillis: Long,
    val isInspecting: Boolean,
    val inspectionRemainingSec: Int,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val lastMoveLabel: String
)

/** Tier Daftar Kesulitan (6 tingkat) untuk pengelompokan puzzle di selector. */
enum class PuzzleTier { EASIEST, EASY, MODERATE, MEDIUM_HARD, VERY_HARD, HARDEST }

/** Snapshot RINGAN untuk HUD (tanpa daftar cubie), aman dipanggil tiap frame. */
data class HudSnapshot(
    val elapsedMs: Long,
    val moveCount: Int,
    val isSolved: Boolean,
    val canUndo: Boolean,
    val canRedo: Boolean,
    val lastMoveLabel: String?,
    val isScrambling: Boolean,
    val isAnimating: Boolean,
    val recommendedScrambleSteps: Int,
    val activePuzzleType: PuzzleType = PuzzleType.CUBE_3X3,
    val finish: FinishMaterial = FinishMaterial.CRYSTAL_GLASS,
    val isInspecting: Boolean = false,
    val inspectionRemainingSec: Int = 0
)

interface PuzzleEngine {
    val puzzleType: PuzzleType
    fun reset()
    fun getAvailableMoves(): List<MoveCommand>
    fun matchesSlice(cubieIndex: Int, move: MoveCommand): Boolean
    fun applyInstantMove(move: MoveCommand)
    fun buildRenderList(activeMove: MoveCommand?, animAngleRad: Float): List<CubieRenderData>
    fun checkSolved(): Boolean
    fun resolveSwipeMove(cubieId: Int, faceNormal: Vec3, worldSwipeDir: Vec3): MoveCommand?
    fun serializeState(): String
    fun restoreState(raw: String): Boolean
}

/**
 * KONTRAK V2 - Spesifikasi framing kamera per puzzle.
 *
 * Jarak kamera dari pusat puzzle = [boundingRadius] x multiplier:
 *  - [boundingRadius]            : radius bola pembatas (worst case saat diacak penuh, sudah termasuk margin bevel/celah).
 *  - [defaultDistanceMultiplier] : jarak awal; seluruh puzzle tampak lega di tengah layar portrait.
 *  - [minDistanceMultiplier]     : batas zoom-in terdekat.
 *  - [maxDistanceMultiplier]     : batas zoom-out terjauh (>= 4.5f agar bisa zoom-out sangat jauh).
 *
 * Ambil nilainya lewat [PuzzleCatalog.getCameraFraming] atau [PuzzleType.cameraFraming].
 */
data class CameraFramingSpec(
    val boundingRadius: Float,
    val defaultDistanceMultiplier: Float,
    val minDistanceMultiplier: Float,
    val maxDistanceMultiplier: Float
) {
    val defaultDistance: Float get() = boundingRadius * defaultDistanceMultiplier

    val minDistance: Float get() = boundingRadius * minDistanceMultiplier

    val maxDistance: Float get() = boundingRadius * maxDistanceMultiplier

    /** Menjepit jarak kamera absolut ke rentang [minDistance]..[maxDistance]. */
    fun clampDistance(distance: Float): Float = MathUtil.clamp(distance, minDistance, maxDistance)

    /** Salinan dengan [boundingRadius] dikali [factor] (mis. bila engine memakai skala dunia berbeda). */
    fun scaledBy(factor: Float): CameraFramingSpec = copy(boundingRadius = boundingRadius * factor)
}

/**
 * Dimensi fisik per puzzle dalam unit dunia (1 unit = 1 keping lapisan kubus 3x3, kira-kira 19 mm dunia nyata).
 *  - [edgeLength] : panjang rusuk karakteristik (kubus = sisi kubus, Pyraminx/Megaminx = rusuk polihedron).
 *  - [cellSize]   : ukuran satu lapisan/keping sepanjang rusuk.
 *  - [gapRatio]   : celah antar-keping sebagai fraksi [cellSize].
 *  - [bevelRatio] : radius chamfer sebagai fraksi [cellSize].
 */
data class PuzzleGeometrySpec(
    val edgeLength: Float,
    val cellSize: Float,
    val gapRatio: Float,
    val bevelRatio: Float,
    val layerCount: Int
) {
    val gap: Float get() = cellSize * gapRatio

    val bevel: Float get() = cellSize * bevelRatio
}
