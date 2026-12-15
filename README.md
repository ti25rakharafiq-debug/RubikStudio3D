# RubikStudio3D

Aplikasi Android Rubik 3D (Kotlin + OpenGL ES 3.0 PBR).

- namespace: `com.rubikstudio.pbr`
- compileSdk 34 / minSdk 24 / targetSdk 34
- Kotlin 1.9.24, AGP 8.4.2, Gradle 8.7, JDK 17

## Kontrak inti (paket `com.rubikstudio.pbr.core`)

- `Math3D.kt` : `Vec3`, `Quat`, `Mat4Ops`, `Ray`
- `PuzzleCatalog.kt` : `PuzzleFamily`, `ShapeWarp`, `PuzzleType`, `FinishMaterial`
- `PuzzleModels.kt` : `ControlMode`, `FaceColor`, `MoveCommand`, `CubieRenderData`,
  `ActiveTurnAnim`, `PuzzleStateSnapshot`, `PuzzleEngine`

CI: `.github/workflows/build_apk.yml` membangun `app-debug.apk` pada setiap push ke `main`.
