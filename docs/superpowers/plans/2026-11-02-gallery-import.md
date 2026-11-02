# 相册导入 Implementation Plan

> 执行方式：superpowers:executing-plans，按任务实施并最终独立审查。

**Goal:** 相册照片进入现有离线草稿和分析流程。
**Architecture:** 系统单选图片 → 私有分析副本 → CaptureSessionViewModel → 既有草稿与三步复核。
**Tech Stack:** Kotlin、Compose、Activity Photo Picker、平台 Bitmap/ExifInterface、Room。
**Spec:** ../specs/2026-11-02-gallery-import-design.md

## 约束与审查重点

不增加存储权限或 SDK；Android 8+；分析输入坐标与副本尺寸一致；保留旧 APK。重点检查取消/重复点击/旋转、损坏或超大图片、EXIF 镜像、注册失败重试、无尺度不输出定量结果。

- [x] 为采样策略与私有文件事务写测试，运行观察失败（7 项失败后实现）。
- [x] 新增 GalleryPhotoImporter.kt / GalleryImportPolicy.kt：受限复制、EXIF、采样、原子输出与失败清理，中文注释。
- [x] 修改 CaptureSessionViewModel.kt：选择/导入状态、来源说明、注册重试；CameraCapture.kt 和 PhoneCameraCapture.kt 加入口并复用复核。
- [x] 更新版本和中文指南；46 项单元测试通过，构建通过，lint 0 错误/16 警告；独立审查发现 2 项并修复。
- [x] 校验 APK 版本、权限、签名及旧包哈希，交付独立安装包。

## 执行记录

- 兼容决策：方向解析改为 AndroidX ExifInterface 1.4.2；系统恢复时先缓存选择结果，病例初始化完成再消费；导入中不初始化相机预览。
- 最终验证命令：`gradlew.bat assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest`，退出码 0。日志 `.codex-build/gallery-reviewed.log`。
- 新增设备级 PNG 八方向逐像素测试，仅编译通过，未执行真机测试。
- APK：`output/vitiligo-v1.5.0-phone-arm64-debug-20261102-203549-804-1.apk`；Android 8+，arm64，版本 1.5.0/6，约 49.59 MiB；旧 7 包哈希未变化。
- 没有提交、合并或推送 Git。既有文件修改保留在当前工作分支。
