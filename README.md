# 斑斓 Android 项目

原生 Kotlin、Jetpack Compose、CameraX、OpenCV 和 Room 项目。当前主线是普通用户版斑斓，原随访版仍有独立构建入口。两版共用拍照、标定、测量、图像对齐、存储和 PDF 导出实现。

- [斑斓使用说明](docs/banlan-user-guide.md)
- [代码与构建入口](app/README.md)
- [文档索引](docs/README.md)

## 构建

需要 JDK 17 和 Android SDK 35。在 Android Studio 的 Build Variants 中选择 banlanDebug 运行斑斓；debug、release 对应原随访版。斑斓包名为 com.example.vitiligo.banlan，数据在独立应用空间。

Windows 构建命令为 .\gradlew.bat :app:assembleBanlanDebug，回归测试为 .\gradlew.bat :app:testBanlanDebugUnitTest :app:testDebugUnitTest。--offline 适用于依赖已下载的开发环境，首次构建需允许下载依赖。

每次 assemble 会将带版本与时间戳的 APK 归档到 output/。build/、.gradle/、.kotlin/、.codex-build/ 是生成物或开发缓存；local.properties 保存当前机器的 SDK 路径。

## 当前边界

斑斓支持本机拍摄、相册外观记录、小斑点、足迹、照片对比与对齐、变化曲线、提醒、手账 PDF、ZIP 导出和删除确认。当前登录入口说明后续同步安排，小贴批次在本机登记。目标手机的实物小贴验收和应用层存储加密仍待完成。
