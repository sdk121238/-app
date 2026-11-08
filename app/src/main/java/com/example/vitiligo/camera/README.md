# camera：拍摄与图像处理

本包负责相机生命周期、原图采集、拍后图像复核、标定和采集阶段的基础图像处理。它连接设备能力与领域分析流程。

## 文件

- `PhoneCameraCapture.kt`：手机大画面预览、紧凑工具栏与并排快门；质控详情和复拍参考层设置通过弹窗查看，保留标准/参考拍摄入口。
- `CaptureSessionViewModel.kt`：跨旋转的拍摄/登记状态、草稿自动保存与提交协调。
- `EditorDraftSnapshot.kt`：轮廓、尺度、正常皮肤点与步骤的可持久化编解码。
- `GalleryPhotoImporter.kt`：把系统选择器 URI 复制为私有 PNG 分析副本，校验类型、读取 EXIF 方向、限制解码内存并统一 sRGB；不修改用户相册。
- `GalleryImportPolicy.kt`：与 Android 无关的采样限制、八方向映射、受限文件复制与临时文件清理，供 JVM 单元测试验证。

- `CameraCapture.kt`：CameraX 预览和拍照；将照片写入应用私有目录；支持病灶轮廓点选、手动比例尺和正常皮肤参考点；调用自动标定与分析，并触发离线保存。
- `ArUcoCalibration.kt`：用 OpenCV 检测标准标记，读取角点、计算 px/mm，透视校正参考块区域，估算逐通道颜色修正参数。
- `ImageQuality.kt`：从图像采样估算曝光、边缘细节和质量提示。属于启发式提示，不是临床质量判定。

相机代码处理像素与 UI 坐标；领域数据模型放在 `domain/model`。新增图像算法时要明确输入坐标、单位、错误情况和是否会改变原始图像。原始照片应保持为原图，不在磁盘上用校正结果覆盖。

## 目录维护说明（2026-11-06）

手机图像采集与复核：CameraX、实时质量提示、ArUco、相册导入和草稿恢复。

当前源码/资源：`ArUcoCalibration.kt`、`CameraCapture.kt`、`CaptureSessionViewModel.kt`、`EditorDraftSnapshot.kt`、`GalleryImportPolicy.kt`、`GalleryPhotoImporter.kt`、`ImageQuality.kt`、`LiveCaptureAnalyzer.kt`、`PhoneCameraCapture.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
