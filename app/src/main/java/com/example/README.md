# com.example 包路径

本目录是当前包名 `com.example.vitiligo` 的中间路径。`example` 表明项目仍使用示例域名命名空间；正式发布时通常应替换为组织或产品的反向域名。

## 子目录

- `vitiligo/`：应用所有 Kotlin 代码所在的根包。

此目录自身不包含独立业务类。更换包名时需整体迁移其子目录并同步 Gradle、Manifest 和测试配置。
