# Android 设备级测试

本目录测试需要运行中的兼容 Android 设备，通过 Android Studio 或 `gradlew connectedDebugAndroidTest` 执行。仅编译测试 APK 不表示测试已在设备通过。

- `java/com/example/vitiligo/camera/GalleryPhotoImporterDeviceTest.kt`：创建真实 PNG、写入八种 EXIF 方向，调用实际解码流程并逐像素验证旋转和镜像，检查结果不会再次按 EXIF 旋转。建议至少在 Android 8/10 与较新系统各运行一次。
- `java/com/example/vitiligo/presentation/CaptureHistoryScreenDeviceTest.kt`：以独立患者/病灶和图片通过真实导航打开历史页，覆盖 0/1/2/3 条历史及实时清空后重新载入；防止异步数据和 LazyColumn 延迟构建混用不同快照。测试结束仅删除自己的患者及临时图片。
