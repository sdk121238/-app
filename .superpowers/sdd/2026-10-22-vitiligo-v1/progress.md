# SDD ledger — plan: docs/superpowers/plans/2026-10-22-vitiligo-v1.md

Pre-flight: shared interfaces checked — Task 1 produces the Android module and package contract consumed by Tasks 2–7; Task 2 produces domain models/contracts consumed by Tasks 3–6; Task 3 produces repositories consumed by Tasks 5–6; Task 4 produces analyzers consumed by Tasks 5–6; Task 5 produces UI/camera flow consumed by Task 6. No naming conflicts found in the plan.

Ruling: no Git worktree or commit history is available — implement in the current workspace and preserve task boundaries in the ledger; cost if wrong: changes cannot be isolated or reverted through Git until the repository is initialized.

Ruling: Gradle/Android SDK are not available on PATH and the current Java is JDK 10 — create a standard Android Gradle project, then discover Android Studio bundled Gradle/SDK or report the environment-limited verification; cost if wrong: local build may require the user to open the project in Android Studio.

Task 1: implementation complete, verification blocked — scaffold and smoke test are present, but `gradlew.bat`/Gradle are unavailable in the workspace and no command-line build could run.
Task 2: implementation complete, verification blocked — domain models, analyzer contracts, implementations, and focused tests are present; JVM test execution is unavailable for the same Gradle constraint.
Task 3: implementation complete, verification blocked — Room entities, DAOs, database, mappers, repositories, and mapping test are present; Room compilation/test execution is unavailable.
Task 4: implementation complete, verification blocked — calibration, quality, area, color, and history guards are present; focused test execution is unavailable.
Task 5: implementation complete, verification blocked — Compose navigation, patient/lesion screens, CameraX permission/preview/capture, and private-file saving are present; instrumentation cannot run without Gradle/device.
Task 6: implementation complete, verification blocked — offline capture workflow and no-op upload source are present; end-to-end test execution is unavailable.
Task 7: documentation complete, verification blocked — README and data format docs are present; assemble/test commands could not execute because no Gradle executable or wrapper is available.

Final review: self-review (no subagent tool) — reviewed routes, duplicate imports, data flow, private image path, and explicit failure states; no further source-level issue was found without a compiler/device.

Task 8: complete — added sampled image exposure/edge-detail guidance with retake option, latest-two capture comparison, area and ΔE trends, and explicit no-registration disclosure. Verification: `gradlew.bat assembleDebug` → BUILD SUCCESSFUL; fresh debug APK timestamp 2026-10-25 20:08:12, 12,183,298 bytes.
Ruling: physical sticker auto-detection/color calibration is deferred until sticker geometry/code/reference colors are provided; server upload is deferred until endpoint/auth/API contract exists. Cost if wrong: V1 remains manual-scale and offline-only rather than the document's fully automated sticker workflow and true remote synchronization.

Task 9: complete — added the printable 54×28 mm DICT_4X4_50 ID 0 target, OpenCV detection and scale extraction, projective swatch sampling, guarded per-channel color correction, local Room v1→v2 metadata migration, and a manual-scale fallback. `gradlew.bat assembleDebug` succeeded on 2026-10-27; fresh debug APK is 195,380,220 bytes. Physical marker recognition and print-size accuracy remain unverified on a phone/printer. Color correction is an engineering approximation from printed sRGB patches, not clinical color calibration.
