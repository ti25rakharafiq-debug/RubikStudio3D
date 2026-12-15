package com.rubikstudio.pbr.core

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
    CUBE_2X2("cube_2x2", "2×2×2 Pocket", "Klasik Saku Cepat", PuzzleFamily.CUBIC, 2, ShapeWarp.NONE, 1),
    CUBE_3X3("cube_3x3", "3×3×3 Standard", "Standar Kompetisi WCA", PuzzleFamily.CUBIC, 3, ShapeWarp.NONE, 2),
    CUBE_4X4("cube_4x4", "4×4×4 Master", "Pusat Ganda & Paritas", PuzzleFamily.CUBIC, 4, ShapeWarp.NONE, 3),
    CUBE_5X5("cube_5x5", "5×5×5 Professor", "5 Lapisan Presisi", PuzzleFamily.CUBIC, 5, ShapeWarp.NONE, 4),
    CUBE_6X6("cube_6x6", "6×6×6 V-Cube 6", "Tantangan Kubus Raksasa", PuzzleFamily.CUBIC, 6, ShapeWarp.NONE, 5),
    MIRROR_3X3("mirror_3x3", "3×3 Mirror Blocks", "Bentuk Asimetris Metalik", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.MIRROR_BUMP, 3),
    WINDMILL_3X3("windmill_3x3", "3×3 Windmill Cube", "Irisan Diagonal Berubah Bentuk", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.WINDMILL_OFFSET, 3),
    SPHERE_3X3("sphere_3x3", "3×3 Rubik Bulat", "Proyeksi Bola Kaca Lengkung", PuzzleFamily.CUBIC_MOD, 3, ShapeWarp.SPHERICAL_GLOBE, 2),
    PYRAMINX("pyraminx", "Pyraminx Segitiga", "Tetrahedron 4 Sumbu Putar", PuzzleFamily.POLYHEDRAL, 3, ShapeWarp.NONE, 2),
    MASTERMORPHIX("mastermorphix", "Mastermorphix", "Piramida Lengkung 4 Warna", PuzzleFamily.POLYHEDRAL, 3, ShapeWarp.NONE, 4),
    SKEWB("skewb", "Skewb Diamond", "Putaran Sumbu Sudut Dalam", PuzzleFamily.POLYHEDRAL, 2, ShapeWarp.NONE, 2),
    MEGAMINX("megaminx", "Megaminx 12-Sisi", "Dodecahedron 12 Permata", PuzzleFamily.POLYHEDRAL, 3, ShapeWarp.NONE, 5);

    val isCubicGrid: Boolean
        get() = family == PuzzleFamily.CUBIC || family == PuzzleFamily.CUBIC_MOD

    companion object {
        fun fromId(id: String): PuzzleType? = values().firstOrNull { it.id == id }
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
