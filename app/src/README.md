# app/src 源代码与测试根目录

Android Gradle Plugin 按 `main` 与 `test` 分离正式应用代码和本机可运行的 JVM 单元测试。当前项目未配置独立的 `androidTest` 测试目录。

## 子目录

- `main/`：安装到设备上的应用代码、Manifest 和资源。
- `test/`：无需启动 Android 设备的 JVM 测试。

新增生产功能应放入 `main/` 对应的 Kotlin 包或资源目录；纯逻辑测试放入 `test/` 相应包路径。
