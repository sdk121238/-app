# Kotlin 源码树

此目录按 Android 包名组织源码。根包为 `com.example.vitiligo`，业务代码依照职责放入 `camera`、`data`、`domain` 和 `presentation` 子包。

## 包路径目录

- `com/`、`com/example/`：包名路径的组成部分，本身不承载独立业务逻辑。
- `com/example/vitiligo/`：应用根包，包含启动 Activity 和 Application 依赖容器。

新增 Kotlin 文件应选择对应职责包，并保留与包声明一致的目录结构。目录分层说明见下级 README。
