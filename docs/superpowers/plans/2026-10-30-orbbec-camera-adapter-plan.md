> 历史设计记录：此功能已在 V1.3 移除，不再作为当前构建或使用说明。

# Orbbec 相机适配实施计划

## 范围

按 `docs/superpowers/specs/2026-10-30-orbbec-camera-adapter-design.md`，接入官方 Wrapper v2.0.6 的 `obsensor_jni`，保留 CameraX 并新增统一相机源抽象和 Orbbec 采集入口。

## 步骤

- [x] 仅包含 Orbbec JNI 库模块，配置 arm64 ABI、NDK/CMake 和原生资源；不包含示例 App、密钥、签名脚本。
- [x] 建立相机来源标识、通用状态与适配器接口，保留现有 CameraX 默认行为。
- [x] 实现 Orbbec USB 设备监听、权限状态、彩色 Pipeline、MJPEG/RGB 解码、节流帧复制和完整资源释放。
- [x] 在采集 UI 加入来源切换和连接反馈；将 Orbbec 彩色图像用于预览、拍照、复用现有拍后分析与离线保存。
- [x] 在现有设备型号字段记录 Orbbec 型号及固件；补充源码中文注释与目录说明。
- [x] 使用 JDK 17 执行 `assembleDebug` 并确认 APK 生成；APK 仅含 arm64 SDK 组件。

## 设备验证限制

本环境没有 Gemini 215 实物，故只能验证源码与 APK 构建；USB 授权弹窗、固件兼容、稳定帧率和图像色彩需在目标手机与相机上确认。

Orbbec 来源复用拍后分析流程；CameraX 实时质量门控尚未推广到外接相机来源。
