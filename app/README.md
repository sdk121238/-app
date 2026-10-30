# app 模块

这里是唯一的 Android 应用模块，包含应用级 Gradle 配置、Manifest、主源码、资源和 JVM 单元测试。应用 ID、SDK 版本、Java/Kotlin 目标版本及第三方库在 `build.gradle.kts` 中维护。

## 子目录

- `src/`：源代码、资源和测试，具体分层见 `src/README.md`；相机采集支持 CameraX 和可选 Orbbec SDK。
- `build/`：Gradle 生成的中间文件、APK 和构建报告；不要手工编辑或提交其内容。

## 本目录文件

- `build.gradle.kts`：定义 Android 插件、SDK、应用 ID、依赖和打包设置。

Orbbec Wrapper v2.0.6 的 `obsensor_jni` 模块从项目根目录的 `.orbbec-android-v2/obsensor_jni` 引用；应用只构建 arm64 SDK。Gemini 215 需 Android USB Host、系统 USB 授权和兼容固件。

典型构建产物为 `build/outputs/apk/debug/app-debug.apk`。修改业务功能时应编辑 `src/` 下的源文件，而不是构建产物。
