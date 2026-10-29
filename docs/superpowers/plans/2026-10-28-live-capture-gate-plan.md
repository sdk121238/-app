# CameraX 实时采集门控 Implementation Plan

> **For agentic workers:** Native execution in the current workspace. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在拍摄预览期间实时识别 ArUco 标定贴并反馈距离、姿态、遮挡、曝光和清晰度，只有稳定合格后才能拍照。

**Architecture:** 在现有 CameraX Preview/ImageCapture 上增加低分辨率 ImageAnalysis，使用单线程、最新帧优先策略把灰度帧交给 OpenCV。实时 analyzer 输出纯反馈数据；Compose 显示检测角点与首要指引，并以帧稳定状态门控 ImageCapture。拍照后沿用现有高分辨率 JPEG 复核、离线保存和分析流程。

**Tech Stack:** Kotlin、CameraX 1.4.1、Jetpack Compose、OpenCV 5.0.0.1。

**Spec:** `docs/superpowers/specs/2026-10-28-live-capture-quality-alignment-design.md`（仅实施“当前执行范围”）。

## Global Constraints

- 不依赖网络；不实现账号、医院权限、审核或远程同步。
- 实时预览使用分析帧；原图仍由现有高分辨率 JPEG 流程保存，不覆盖原始照片。
- CameraX `ImageProxy` 必须在所有处理路径 finally 关闭；分析使用 `STRATEGY_KEEP_ONLY_LATEST`，不得阻塞预览。
- 距离以标记画面相对尺寸给出靠近/后退提示；姿态用四边透视差异作工程近似，不显示未经相机内参验证的厘米距离或精确角度。
- 拍照需 ID 0 唯一、贴片完整、距离/倾斜/曝光/清晰度通过并连续稳定多帧；帧状态丢失/陈旧时立即关闭拍摄。
- 设备阈值集中管理并注明待真机验证；不声称临床验证。
- 不添加或运行测试；以 `assembleDebug` 编译验证。

## Review Focus

- 横竖屏旋转、裁切与 PreviewView 的坐标变换：角点框必须与预览中贴片对齐。
- `ImageProxy` 处理异常、OpenCV 未初始化、错误 ID、多标记及检测丢失：资源释放正确且拍照保持禁用。
- 低端设备无法跟上帧率：丢帧不堆积，预览保持流畅，陈旧状态不能允许拍照。
- 相机权限拒绝或初始化失败：原有恢复/返回路径仍然可用。

### Task 1: Implement live marker/quality analyzer and capture gate

**Files:**
- Create: `app/src/main/java/com/example/vitiligo/camera/LiveCaptureAnalyzer.kt`
- Modify: `app/src/main/java/com/example/vitiligo/camera/CameraCapture.kt`
- Modify: `.superpowers/sdd/2026-10-28-live-capture-gate/progress.md`

**Interfaces:**
- `LiveFrameReport`: marker ID/status/corners, frame dimensions/rotation, size ratio, tilt ratio, exposure, clipped-pixel fraction, sharpness, stable frame count, primary guidance, and `canCapture`.
- `LiveCaptureAnalyzer`: consumes CameraX `ImageProxy`, samples the Y plane using row/pixel stride, runs OpenCV marker detection and frame metrics, and emits a report; always closes the proxy.
- `LiveCaptureThresholds`: one place for target relative-size range, perspective tolerance, exposure/clipping, sharpness, stability count, analyzer cadence, and report freshness.

- [x] Convert CameraX YUV luma plane into grayscale Mat respecting `rowStride` and `pixelStride`; perform OpenCV DICT_4X4_50 detection at a throttled rate and emit actionable failure states.
- [x] Calculate normalized target size/center, opposite-edge perspective ratios, luma exposure/clipping, and lightweight Laplacian sharpness; require stable corners for consecutive valid frames before setting `canCapture`.
- [x] Bind Preview, ImageCapture, and ImageAnalysis together in a shared ViewPort; use `STRATEGY_KEEP_ONLY_LATEST` and a dedicated single-thread executor.
- [x] Map analyzer corners to PreviewView coordinates and draw a live quadrilateral; display distance/pose/occlusion/exposure/sharpness guidance and disable the shutter unless the latest stable report passes.
- [x] Preserve existing permission/error handling and high-resolution capture callback; stop/clear analyzer and executor when the camera screen leaves composition.
- [x] Run `gradlew.bat assembleDebug` using the configured JDK 17/Gradle home; inspect full output and confirm APK output exists.

## Completion Notes

- Device validation is pending: CameraX coordinate overlay, thresholds, performance, and actual print/camera behavior must be checked on target phones.
- This task does not implement post-capture planar area measurement or historical image registration; those remain later work from the broader requirements.
- Exposure, clipped highlights, and sharpness are measured outside the projected sticker quadrilateral so printed black/white patches do not skew scene QC.
