# Kotlin 源码树

此目录按 Android 包名组织源码。根包为 `com.example.vitiligo`，业务代码依照职责放入 `camera`、`data`、`domain` 和 `presentation` 子包。

## 包路径目录

- `com/`、`com/example/`：包名路径的组成部分，本身不承载独立业务逻辑。
- `com/example/vitiligo/`：应用根包，包含启动 Activity 和 Application 依赖容器。

新增 Kotlin 文件应选择对应职责包，并保留与包声明一致的目录结构。目录分层说明见下级 README。

## 目录维护说明（2026-11-06）

Kotlin/Java 源码根目录；java 是 Android 的约定目录名，本项目实现使用 Kotlin。

子目录：[com/](com/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
