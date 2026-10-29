# SDD ledger — plan: docs/superpowers/plans/2026-10-28-live-capture-gate-plan.md

Ruling: Work in the existing workspace because it has no Git repository/worktree support; preserve the current files and verify through a fresh Gradle debug build.

Scope: User explicitly selected CameraX real-time frame analysis and shutter gating. Backend login, hospital authorization, review, remote synchronization, and the later historical image-registration scope are deferred.

Task 1: complete — added low-resolution CameraX ImageAnalysis using `STRATEGY_KEEP_ONLY_LATEST`; OpenCV detects unique DICT_4X4_50 ID 0, projects the full sticker and neutral patches, checks relative size/position/perspective, patch visibility/contrast, skin-region exposure/highlight clipping/sharpness, and consecutive frame stability. Preview, capture and analysis share a PreviewView ViewPort; overlay corners are mapped into preview coordinates. The shutter requires a fresh passing report and rechecks freshness on click. ImageProxy is always closed; analysis and camera use cases are stopped on disposal. `gradlew.bat assembleDebug` → BUILD SUCCESSFUL; APK at `app/build/outputs/apk/debug/app-debug.apk`.

Review: independent read-only reviewer found one critical homography unit mismatch (mm output vs px ROI), two important gate problems (stability persisted across analyzer pauses; dark-pixel clipping counted printed ArUco black), and one minor stale-success overlay issue. Fixed all four: scale inverse homography to 5 px/mm, reset stability after >650 ms gap and timestamp after processing, calculate exposure/highlight/sharpness outside sticker polygon, recheck shutter report age on click, suppress stale overlay and replace guidance when coordinate mapping is unavailable. Rebuilt successfully after fixes.

Verification scope: no unit/instrumentation tests were added or run as instructed by the workspace task policy. Build verification passed; no physical Android device was available in this turn, so threshold suitability, preview overlay alignment and frame performance remain device validations.

Ruling: initial distance thresholds use marker size relative to the shorter analysis-frame dimension; the app reports relative “move closer/back” guidance rather than centimeters because no device camera intrinsics are calibrated — cost if wrong: target phones may require threshold tuning.

Ruling: green shutter eligibility requires five stable analyzed frames and expires after 900 ms; an inter-frame gap greater than 650 ms resets stability — cost if wrong: slow devices may need a larger continuity window or may take longer to enable capture.
