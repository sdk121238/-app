# app 模块

这里是唯一的 Android 应用模块，包含应用级 Gradle 配置、Manifest、主源码、资源和 JVM 单元测试。应用 ID、SDK 版本、Java/Kotlin 目标版本及第三方库在 `build.gradle.kts` 中维护。

## 子目录

- `src/`：原生 Kotlin 界面、手机 CameraX 采集、图像算法、Room 存储和单元测试。
- `build/`：Gradle 生成的中间文件、APK 和构建报告；不要手工编辑或提交其内容。

## 本目录文件

- `build.gradle.kts`：定义 Android 插件、SDK、应用 ID、依赖和打包设置。


`build/outputs/apk/debug/app-debug.apk` 是工具生成的标准构建文件。每次 `assembleDebug` 还会自动保存独立安装包到项目根目录的 `output/`，文件名含版本号、phone、arm64 和毫秒时间戳，不覆盖已有文件。修改业务功能时应编辑 `src/` 下的源文件。
