# JVM 测试源码根

Gradle 的本地单元测试从此处按包路径发现。虽然目录名是 `java`，测试代码可以使用 Kotlin。

## 子目录

- `com/example/vitiligo/`：与应用包名对应的测试树。

这些测试运行在开发机 JVM 上；若测试依赖 Android framework、CameraX 生命周期或真实 Room SQLite 行为，应使用合适的 Robolectric 或 instrumentation 测试配置，而不能假设本目录自动提供设备环境。
