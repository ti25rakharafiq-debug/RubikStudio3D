package com.rubikstudio.pbr.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class PuzzleFamily { CUBIC, CUBIC_MOD, POLYHEDRAL }

enum class ShapeWarp { NONE, MIRROR_BUMP, WINDMILL_OFFSET, SPHERICAL_GLOBE }

enum class PuzzleType(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val family: PuzzleFamily,
    val gridN: Int,
    val warp: ShapeWarp,
    val difficultyStars: Int
) {
    CUBE_2X2("cube_2x2", "2×2×2 Pocket", "Pocket Cube 8 Keping Sudut", PuzzleFamily.CUBIC, 2, ShapeWarp.NONE, 1),
    CUBE_3X3("cube_3x3", "3×3×3 Standard", "Standar Kompetisi WCA", PuzzleFamily.CUBIC, 3, ShapeWarp.NONE, 2),
    CUBE_4X4("cube_4x4", "4×4×4 Master", "Pusat Ganda & Paritas", PuzzleFamily.CUBIC, 4, ShapeWarp.NONE, 3),
    CUBE_5X5("cube_5x5", "5×5×5 Professor", "5 Lapisan Presisi", PuzzleFamily.CUBIC, 5, ShapeWarp.NONE, 4),
    CUBE_6X6("cube_6x6", "6×6×6 V-Cube 6", "Tantangan Kubus Raksasa", PuzzleFamily.CUBIC, 6, ShapeWarp.NONE, 5),
    MIRROR_3X3("mirror_3x3", "3×3 Mirror Blocks", "Metalik Monokrom Asimetris", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.MIRROR_BUMP, 3),
    WINDMILL_3X3("windmill_3x3", "3×3 Windmill Cube", "Irisan Diagonal Kincir Angin", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.WINDMILL_OFFSET, 3),
    SPHERE_3X3("sphere_3x3", "3×3 Rubik Bulat", "Kubus 3×3 Berbentuk Bola", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.SPHERICAL_GLOBE, 2),
    PYRAMINX("pyraminx", "Pyraminx Segitiga", "Tetrahedron 4 Sumbu Putar", PuzzleFamily.POLYHEDRAL, 3, ShapeWarp.NONE, 2),
    MASTERMORPHIX("mastermorphix", "Mastermorphix", "Piramida Lengkung 4 Warna", PuzzleFamily.POLYHEDRAL, 3, ShapeWarp.NONE, 4),
    SKEWB("skewb", "Skewb", "Putaran Diagonal Sumbu Sudut", PuzzleFamily.POLYHEDRAL, 2, ShapeWarp.NONE, 2),
    MEGAMINX("megaminx", "Megaminx 12-Sisi", "Dodecahedron 12 Permata", PuzzleFamily.POLYHEDRAL, 3, ShapeWarp.NONE, 5),
    PUZZLE_1X1("puzzle_1x1", "1x1x1", "Kubus Tunggal 6 Sisi", PuzzleFamily.CUBIC, 1, ShapeWarp.NONE, 1),
    PUZZLE_2X2X1("puzzle_2x2x1", "2x2x1", "Menara Pipih 4 Keping", PuzzleFamily.CUBIC, 2, ShapeWarp.NONE, 1),
    IVY_CUBE("ivy_cube", "Ivy Cube", "Putaran Sudut 4 Kelopak", PuzzleFamily.CUBIC_MOD, 2, ShapeWarp.NONE, 1),
    REDI_CUBE("redi_cube", "Redi Cube", "Putaran Sudut Bentuk Kelopak", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.NONE, 2),
    FISHER_CUBE("fisher_cube", "Fisher Cube", "Mod 3x3 Putaran Sudut", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.NONE, 3),
    SQUARE_1("square_1", "Square-1", "Dua Lapis Bentuk Berubah", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.NONE, 5),
    GIGAMINX("gigaminx", "Gigaminx", "Megaminx 5 Lapis", PuzzleFamily.POLYHEDRAL, 5, ShapeWarp.NONE, 5),
    PUZZLE_7X7("puzzle_7x7", "7x7x7", "Kubus 7 Lapisan", PuzzleFamily.CUBIC, 7, ShapeWarp.NONE, 5),
    GHOST_CUBE("ghost_cube", "Ghost Cube", "Mod 3x3 Keping Tak Seragam", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.NONE, 5),
    PETAMINX("petaminx", "Petaminx", "Megaminx 7 Lapis", PuzzleFamily.POLYHEDRAL, 7, ShapeWarp.NONE, 5);

    val isCubicGrid: Boolean
        get() = family == PuzzleFamily.CUBIC || family == PuzzleFamily.CUBIC_MOD

    /**
     * Jumlah keping permukaan pada puzzle berbasis grid kubik (inti tersembunyi tidak dihitung):
     * N^3 - (N-2)^3 -> 2x2 = 8, 3x3 = 26, 4x4 = 56, 5x5 = 98, 6x6 = 152. Bukan grid kubik -> 0.
     */
    val surfaceCubieCount: Int
        get() {
            if (!isCubicGrid) return 0
            val inner = (gridN - 2).coerceAtLeast(0)
            return gridN * gridN * gridN - inner * inner * inner
        }

    /** Pintasan ke [PuzzleCatalog.getCameraFraming]. */
    fun cameraFraming(): CameraFramingSpec = PuzzleCatalog.getCameraFraming(this)

    companion object {
        fun fromId(id: String): PuzzleType? = values().firstOrNull { it.id == id }

        /** Pintasan ke [PuzzleCatalog.getCameraFraming]. */
        fun getCameraFraming(type: PuzzleType): CameraFramingSpec = PuzzleCatalog.getCameraFraming(type)
    }
}

enum class FinishMaterial(
    val id: String,
    val displayName: String,
    val roughness: Float,
    val metallic: Float,
    val clearcoat: Float,
    val glassAlpha: Float,
    val rimBoost: Float,
    val isMonochromeMetal: Boolean
) {
    CRYSTAL_GLASS("crystal_glass", "Crystal Glass", 0.08f, 0.05f, 1.0f, 0.86f, 0.85f, false),
    MIRROR_TITANIUM("mirror_titanium", "Mirror Titanium", 0.14f, 0.96f, 0.6f, 1.0f, 0.70f, true),
    CARBON_GOLD("carbon_gold", "Carbon & Gold", 0.28f, 0.75f, 0.85f, 1.0f, 0.60f, false),
    FROSTED_QUARTZ("frosted_quartz", "Frosted Quartz", 0.34f, 0.08f, 0.75f, 0.90f, 0.90f, false),
    NEON_OBSIDIAN("neon_obsidian", "Neon Obsidian", 0.12f, 0.35f, 1.0f, 0.92f, 1.0f, false),
    CLASSIC_COMPETITION("classic_competition", "Classic Gloss", 0.18f, 0.02f, 0.65f, 1.0f, 0.35f, false);

    companion object {
        fun fromId(id: String): FinishMaterial? = values().firstOrNull { it.id == id }
    }
}

/**
 * Mirror Blocks dunia nyata: SATU warna metalik (perak) di semua sisi luar, sisi dalam gelap,
 * dan tiap sumbu punya ketebalan 3 lapisan yang BERBEDA sehingga 26 keping berukuran unik
 * (9 nilai ketebalan semuanya berbeda -> tiap triple ukuran keping unik). Jumlah ketebalan per
 * sumbu = 3.0, jadi kondisi solved tetap berupa kubus 3x3x3 yang rata.
 *
 * Indeks sumbu: 0 = X, 1 = Y, 2 = Z. Indeks lapisan 0..2 dari sisi negatif ke positif.
 */
object MirrorBlocksSpec {
    const val GRID_N: Int = 3

    /** Jarak antar pusat lapisan pada inti 3x3 seragam (unit dunia). */
    const val PITCH: Float = 1.0f

    val THICKNESS_X: List<Float> = listOf(0.54f, 0.96f, 1.50f)
    val THICKNESS_Y: List<Float> = listOf(0.60f, 0.98f, 1.42f)
    val THICKNESS_Z: List<Float> = listOf(0.50f, 1.02f, 1.48f)

    /** Semua sisi luar memakai perak metalik; sisi dalam gelap. */
    val OUTER_COLOR: FaceColor = FaceColor.SILVER
    val INNER_COLOR: FaceColor = FaceColor.CORE_DARK

    /** Finish bawaan: titanium cermin monokrom. */
    val DEFAULT_FINISH: FinishMaterial = FinishMaterial.MIRROR_TITANIUM

    private val SQRT3: Float = sqrt(3f)

    fun thickness(axis: Int): List<Float> {
        require(axis in 0..2) { "axis harus 0..2, bukan $axis" }
        return when (axis) {
            0 -> THICKNESS_X
            1 -> THICKNESS_Y
            else -> THICKNESS_Z
        }
    }

    /** Batas lapisan sepanjang [axis]: 4 nilai dari -total/2 sampai +total/2 (rata saat solved). */
    fun layerBoundaries(axis: Int): List<Float> {
        val t = thickness(axis)
        var cursor = -t.sum() / 2f
        val out = ArrayList<Float>(t.size + 1)
        out.add(cursor)
        for (v in t) {
            cursor += v
            out.add(cursor)
        }
        return out
    }

    /** Pusat lapisan sepanjang [axis] pada kondisi solved (3 nilai). */
    fun layerCenters(axis: Int): List<Float> {
        val b = layerBoundaries(axis)
        return List(b.size - 1) { (b[it] + b[it + 1]) / 2f }
    }

    /** Ukuran (lebar X, tinggi Y, tebal Z) keping pada indeks lapisan ([ix], [iy], [iz]). */
    fun pieceSize(ix: Int, iy: Int, iz: Int): Vec3 =
        Vec3(THICKNESS_X[ix], THICKNESS_Y[iy], THICKNESS_Z[iz])

    /** Ketebalan lapisan terbesar di antara semua sumbu (1.50f). */
    val maxThickness: Float
        get() = maxOf(THICKNESS_X.max(), THICKNESS_Y.max(), THICKNESS_Z.max())

    /**
     * Jangkauan setengah-sisi terburuk per sumbu saat diacak penuh: keping tertebal bisa berada di slot
     * inti seragam (pusat di +-[PITCH]) sehingga mencuat sejauh PITCH + maxThickness/2 = 1.75f.
     */
    val worstCaseHalfReach: Float
        get() = PITCH + maxThickness / 2f

    /** Radius bola pembatas terburuk (sudut kubus terjauh) tanpa margin keamanan. */
    val worstCaseCornerRadius: Float
        get() = SQRT3 * worstCaseHalfReach

    /** Daftar pelanggaran spesifikasi; kosong bila valid. */
    fun validate(): List<String> {
        val problems = ArrayList<String>()
        for (axis in 0..2) {
            val t = thickness(axis)
            if (t.size != GRID_N) problems.add("Mirror axis $axis: jumlah lapisan ${t.size} != $GRID_N")
            if (abs(t.sum() - GRID_N.toFloat()) > 1e-3f) problems.add("Mirror axis $axis: total ketebalan ${t.sum()} != $GRID_N")
        }
        val all = THICKNESS_X + THICKNESS_Y + THICKNESS_Z
        if (all.toSet().size != all.size) problems.add("Mirror: nilai ketebalan tidak unik")
        return problems
    }
}

/**
 * Katalog 12 puzzle + spesifikasi geometri & framing kamera (Kontrak V2).
 * Skala dunia: 1 unit = 1 keping lapisan kubus 3x3.
 */
object PuzzleCatalog {

    /** Margin 3% di atas radius geometris murni (bevel, celah, overshoot animasi). */
    const val BOUNDING_SAFETY: Float = 1.03f

    /** Batas zoom-in terdekat (kali boundingRadius). */
    const val ZOOM_MIN_MULTIPLIER: Float = 1.25f

    /** Batas zoom-out terjauh (kali boundingRadius), mendukung zoom-out sangat jauh. */
    const val ZOOM_MAX_MULTIPLIER: Float = 5.0f

    /** SPHERE_3X3: radius bola hasil proyeksi globe. */
    const val SPHERE_GLOBE_RADIUS: Float = 1.80f

    /** SPHERE_3X3: tambahan radius bila proyeksi globe hanya sebagian (blend) atau ada bevel. */
    const val SPHERE_BLEND_ALLOWANCE: Float = 0.20f

    /** WINDMILL_3X3: tonjolan maksimum per sumbu akibat offset kincir. */
    const val WINDMILL_OFFSET_REACH: Float = 0.10f

    private val SQRT3: Float = sqrt(3f)
    private val SQRT5: Float = sqrt(5f)
    private val SQRT6: Float = sqrt(6f)

    val allTypes: List<PuzzleType> = PuzzleType.values().toList()

    /** Jari-jari lingkungan kubus dengan rusuk [edge] (jarak pusat ke sudut). */
    private fun cubeCornerRadius(edge: Float): Float = edge * 0.5f * SQRT3

    /** Jari-jari lingkungan tetrahedron beraturan dengan rusuk [edge]. */
    private fun tetraCircumRadius(edge: Float): Float = edge * SQRT6 / 4f

    /** Jari-jari lingkungan dodecahedron beraturan dengan rusuk [edge]. */
    private fun dodecaCircumRadius(edge: Float): Float = edge * SQRT3 * (1f + SQRT5) / 4f

    /** Dimensi fisik, celah antar-keping, dan bevel setiap puzzle. */
    fun getGeometry(type: PuzzleType): PuzzleGeometrySpec = when (type) {
        PuzzleType.CUBE_2X2 -> PuzzleGeometrySpec(2.0f, 1.0f, 0.045f, 0.12f, 2)
        PuzzleType.CUBE_3X3 -> PuzzleGeometrySpec(3.0f, 1.0f, 0.040f, 0.11f, 3)
        PuzzleType.CUBE_4X4 -> PuzzleGeometrySpec(4.0f, 1.0f, 0.036f, 0.10f, 4)
        PuzzleType.CUBE_5X5 -> PuzzleGeometrySpec(5.0f, 1.0f, 0.032f, 0.09f, 5)
        PuzzleType.CUBE_6X6 -> PuzzleGeometrySpec(6.0f, 1.0f, 0.030f, 0.08f, 6)
        PuzzleType.MIRROR_3X3 -> PuzzleGeometrySpec(3.0f, 1.0f, 0.030f, 0.06f, 3)
        PuzzleType.WINDMILL_3X3 -> PuzzleGeometrySpec(3.0f, 1.0f, 0.045f, 0.10f, 3)
        PuzzleType.SPHERE_3X3 -> PuzzleGeometrySpec(3.0f, 1.0f, 0.055f, 0.14f, 3)
        PuzzleType.PYRAMINX -> PuzzleGeometrySpec(5.0f, 5.0f / 3f, 0.030f, 0.10f, 3)
        PuzzleType.MASTERMORPHIX -> PuzzleGeometrySpec(3.0f, 1.0f, 0.040f, 0.16f, 3)
        PuzzleType.SKEWB -> PuzzleGeometrySpec(3.0f, 1.5f, 0.040f, 0.08f, 2)
        PuzzleType.MEGAMINX -> PuzzleGeometrySpec(2.4f, 0.8f, 0.035f, 0.10f, 3)
        PuzzleType.PUZZLE_1X1 -> PuzzleGeometrySpec(2.0f, 2.0f, 0.030f, 0.12f, 1)
        PuzzleType.PUZZLE_2X2X1 -> PuzzleGeometrySpec(2.0f, 1.0f, 0.045f, 0.12f, 2)
        PuzzleType.IVY_CUBE -> PuzzleGeometrySpec(2.0f, 1.0f, 0.045f, 0.12f, 2)
        PuzzleType.REDI_CUBE -> PuzzleGeometrySpec(3.0f, 1.0f, 0.040f, 0.10f, 3)
        PuzzleType.FISHER_CUBE -> PuzzleGeometrySpec(3.0f, 1.0f, 0.040f, 0.10f, 3)
        PuzzleType.SQUARE_1 -> PuzzleGeometrySpec(3.0f, 1.0f, 0.035f, 0.08f, 3)
        PuzzleType.GIGAMINX -> PuzzleGeometrySpec(3.0f, 0.6f, 0.030f, 0.09f, 5)
        PuzzleType.PUZZLE_7X7 -> PuzzleGeometrySpec(7.0f, 1.0f, 0.026f, 0.07f, 7)
        PuzzleType.GHOST_CUBE -> PuzzleGeometrySpec(3.0f, 1.0f, 0.040f, 0.12f, 3)
        PuzzleType.PETAMINX -> PuzzleGeometrySpec(3.4f, 0.486f, 0.026f, 0.08f, 7)
    }

    /** Radius bola pembatas saat puzzle diacak penuh (termasuk margin keamanan). */
    fun getBoundingRadius(type: PuzzleType): Float {
        val geo = getGeometry(type)
        return when (type) {
            PuzzleType.CUBE_2X2,
            PuzzleType.CUBE_3X3,
            PuzzleType.CUBE_4X4,
            PuzzleType.CUBE_5X5,
            PuzzleType.CUBE_6X6 -> cubeCornerRadius(geo.edgeLength) * BOUNDING_SAFETY
            PuzzleType.MIRROR_3X3 -> MirrorBlocksSpec.worstCaseCornerRadius * BOUNDING_SAFETY
            PuzzleType.WINDMILL_3X3 -> SQRT3 * (geo.edgeLength * 0.5f + WINDMILL_OFFSET_REACH) * BOUNDING_SAFETY
            PuzzleType.SPHERE_3X3 -> SPHERE_GLOBE_RADIUS + SPHERE_BLEND_ALLOWANCE
            PuzzleType.PYRAMINX -> tetraCircumRadius(geo.edgeLength) * BOUNDING_SAFETY
            PuzzleType.MASTERMORPHIX,
            PuzzleType.SKEWB -> cubeCornerRadius(geo.edgeLength) * BOUNDING_SAFETY
            PuzzleType.MEGAMINX -> dodecaCircumRadius(geo.edgeLength) * BOUNDING_SAFETY
            PuzzleType.PUZZLE_1X1,
            PuzzleType.PUZZLE_2X2X1,
            PuzzleType.IVY_CUBE,
            PuzzleType.REDI_CUBE,
            PuzzleType.FISHER_CUBE,
            PuzzleType.SQUARE_1,
            PuzzleType.PUZZLE_7X7 -> cubeCornerRadius(geo.edgeLength) * BOUNDING_SAFETY
            PuzzleType.GHOST_CUBE -> cubeCornerRadius(geo.edgeLength) * 1.12f * BOUNDING_SAFETY
            PuzzleType.GIGAMINX,
            PuzzleType.PETAMINX -> dodecaCircumRadius(geo.edgeLength) * BOUNDING_SAFETY
        }
    }

    /**
     * Pengali jarak awal. Siluet puzzle lebih kecil dari bola pembatas, jadi nilai ~3.4..3.8
     * menempatkan puzzle lega di tengah layar portrait (dirancang untuk FOV vertikal lebar ~70 derajat).
     */
    private fun defaultMultiplierFor(type: PuzzleType): Float = when (type) {
        PuzzleType.CUBE_2X2 -> 3.50f
        PuzzleType.CUBE_3X3 -> 3.50f
        PuzzleType.CUBE_4X4 -> 3.50f
        PuzzleType.CUBE_5X5 -> 3.60f
        PuzzleType.CUBE_6X6 -> 3.60f
        PuzzleType.MIRROR_3X3 -> 3.70f
        PuzzleType.WINDMILL_3X3 -> 3.55f
        PuzzleType.SPHERE_3X3 -> 3.80f
        PuzzleType.PYRAMINX -> 3.40f
        PuzzleType.MASTERMORPHIX -> 3.50f
        PuzzleType.SKEWB -> 3.50f
        PuzzleType.MEGAMINX -> 3.60f
        PuzzleType.PUZZLE_1X1 -> 3.50f
        PuzzleType.PUZZLE_2X2X1 -> 3.50f
        PuzzleType.IVY_CUBE -> 3.50f
        PuzzleType.REDI_CUBE -> 3.55f
        PuzzleType.FISHER_CUBE -> 3.55f
        PuzzleType.SQUARE_1 -> 3.55f
        PuzzleType.GIGAMINX -> 3.60f
        PuzzleType.PUZZLE_7X7 -> 3.70f
        PuzzleType.GHOST_CUBE -> 3.70f
        PuzzleType.PETAMINX -> 3.65f
    }

    private val framingCache: Map<PuzzleType, CameraFramingSpec> by lazy {
        PuzzleType.values().associateWith { t ->
            CameraFramingSpec(
                boundingRadius = getBoundingRadius(t),
                defaultDistanceMultiplier = defaultMultiplierFor(t),
                minDistanceMultiplier = ZOOM_MIN_MULTIPLIER,
                maxDistanceMultiplier = ZOOM_MAX_MULTIPLIER
            )
        }
    }

    /** KONTRAK V2: framing kamera untuk [type] (objek di-cache, aman dipanggil tiap frame). */
    fun getCameraFraming(type: PuzzleType): CameraFramingSpec = framingCache.getValue(type)

    /**
     * Jarak kamera yang memuat bola pembatas dengan fraksi [fillFraction] dari sisi layar tersempit,
     * dihitung dari FOV vertikal [fovYRad] dan [aspect] (lebar/tinggi), lalu dijepit ke rentang zoom.
     */
    fun fitDistance(type: PuzzleType, fovYRad: Float, aspect: Float, fillFraction: Float = 0.82f): Float {
        val framing = getCameraFraming(type)
        val safeAspect = if (aspect > 0.01f) aspect else 1f
        val halfV = fovYRad * 0.5f
        val halfH = atan(tan(halfV) * safeAspect)
        val half = min(halfV, halfH)
        if (half <= 1e-4f) return framing.defaultDistance
        val fill = MathUtil.clamp(fillFraction, 0.3f, 1f)
        return framing.clampDistance(framing.boundingRadius / (fill * sin(half)))
    }

    /** Peta 22 puzzle ke 6 tier Daftar Kesulitan. */
    fun getTier(type: PuzzleType): PuzzleTier = when (type) {
        PuzzleType.PUZZLE_1X1,
        PuzzleType.PUZZLE_2X2X1,
        PuzzleType.IVY_CUBE -> PuzzleTier.EASIEST
        PuzzleType.CUBE_2X2,
        PuzzleType.PYRAMINX,
        PuzzleType.REDI_CUBE,
        PuzzleType.SPHERE_3X3 -> PuzzleTier.EASY
        PuzzleType.CUBE_3X3,
        PuzzleType.SKEWB,
        PuzzleType.FISHER_CUBE,
        PuzzleType.WINDMILL_3X3 -> PuzzleTier.MODERATE
        PuzzleType.CUBE_4X4,
        PuzzleType.MEGAMINX,
        PuzzleType.MIRROR_3X3,
        PuzzleType.MASTERMORPHIX -> PuzzleTier.MEDIUM_HARD
        PuzzleType.CUBE_5X5,
        PuzzleType.CUBE_6X6,
        PuzzleType.SQUARE_1,
        PuzzleType.GIGAMINX -> PuzzleTier.VERY_HARD
        PuzzleType.PUZZLE_7X7,
        PuzzleType.GHOST_CUBE,
        PuzzleType.PETAMINX -> PuzzleTier.HARDEST
    }

    private val tierMap: Map<PuzzleTier, List<PuzzleType>> by lazy {
        PuzzleTier.values().associateWith { t -> allTypes.filter { getTier(it) == t } }
    }

    /** Daftar puzzle dalam [tier] (urutan deklarasi enum, di-cache). */
    fun typesInTier(tier: PuzzleTier): List<PuzzleType> = tierMap.getValue(tier)

    /** Jumlah langkah acak yang memadai untuk tiap puzzle. */
    fun recommendedScrambleSteps(type: PuzzleType): Int = when (type) {
        PuzzleType.PUZZLE_1X1 -> 6
        PuzzleType.PUZZLE_2X2X1 -> 12
        PuzzleType.IVY_CUBE -> 12
        PuzzleType.REDI_CUBE -> 18
        PuzzleType.FISHER_CUBE, PuzzleType.GHOST_CUBE -> 25
        PuzzleType.SQUARE_1 -> 20
        PuzzleType.PUZZLE_7X7 -> 80
        PuzzleType.GIGAMINX -> 60
        PuzzleType.PETAMINX -> 80
        PuzzleType.CUBE_2X2 -> 14
        PuzzleType.CUBE_3X3, PuzzleType.MIRROR_3X3, PuzzleType.WINDMILL_3X3, PuzzleType.SPHERE_3X3 -> 25
        PuzzleType.CUBE_4X4 -> 40
        PuzzleType.CUBE_5X5 -> 50
        PuzzleType.CUBE_6X6 -> 60
        PuzzleType.PYRAMINX, PuzzleType.SKEWB -> 18
        PuzzleType.MASTERMORPHIX -> 20
        PuzzleType.MEGAMINX -> 50
    }

    /** Finish bawaan: Mirror Blocks = titanium cermin monokrom, lainnya Crystal Glass. */
    fun defaultFinish(type: PuzzleType): FinishMaterial = when (type) {
        PuzzleType.MIRROR_3X3 -> MirrorBlocksSpec.DEFAULT_FINISH
        else -> FinishMaterial.CRYSTAL_GLASS
    }

    /** True bila puzzle di dunia nyata berwarna satu logam (semua sisi luar sama). */
    fun isMonochromeMetal(type: PuzzleType): Boolean = type == PuzzleType.MIRROR_3X3

    /** Daftar pelanggaran konsistensi katalog; kosong bila semua valid (berguna untuk unit test). */
    fun validate(): List<String> {
        val problems = ArrayList<String>()
        val types = PuzzleType.values()
        if (types.size != 22) problems.add("Jumlah PuzzleType ${types.size} != 22")
        if (types.map { it.id }.toSet().size != types.size) problems.add("id PuzzleType tidak unik")
        for (t in types) {
            val f = getCameraFraming(t)
            if (f.boundingRadius <= 0f) problems.add("${t.id}: boundingRadius <= 0")
            if (f.minDistanceMultiplier < 1.2f) problems.add("${t.id}: min multiplier terlalu kecil")
            if (f.maxDistanceMultiplier < 4.5f) problems.add("${t.id}: max multiplier < 4.5")
            if (f.defaultDistanceMultiplier <= f.minDistanceMultiplier ||
                f.defaultDistanceMultiplier >= f.maxDistanceMultiplier
            ) {
                problems.add("${t.id}: default multiplier di luar rentang zoom")
            }
        }
        problems.addAll(MirrorBlocksSpec.validate())
        return problems
    }
}
