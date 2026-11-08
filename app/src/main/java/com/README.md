# com 包名段

这是 Kotlin 包名 `com.example.vitiligo` 的第一段目录。它用于匹配源文件的 package 声明，不直接存放应用功能。

## 子目录

- `example/`：项目当前使用的示例组织段。

Android 发布前如需更换正式包名，应同步调整包声明、目录结构、Gradle 的 `namespace` 与 `applicationId`、Manifest 引用和相关导航/测试配置。

## 目录维护说明（2026-11-06）

反向域名包的第一层，维持源码路径与 package 声明一致，不放置业务实现。

子目录：[example/](example/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
