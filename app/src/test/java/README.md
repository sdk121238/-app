# JVM 测试源码根

Gradle 的本地单元测试从此处按包路径发现。虽然目录名是 `java`，测试代码可以使用 Kotlin。

## 子目录

- `com/example/vitiligo/`：与应用包名对应的测试树。

这些测试运行在开发机 JVM 上；若测试依赖 Android framework、CameraX 生命周期或真实 Room SQLite 行为，应使用合适的 Robolectric 或 instrumentation 测试配置，而不能假设本目录自动提供设备环境。

## 目录维护说明（2026-11-06）

Kotlin/Java 源码根目录；java 是 Android 的约定目录名，本项目实现使用 Kotlin。

子目录：[com/](com/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
