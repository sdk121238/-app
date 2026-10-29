# gradle 构建工具配置

本目录存放 Gradle Wrapper 等项目级构建工具配置，使开发者无需手动安装指定版本的 Gradle 即可通过包装脚本运行构建。

## 子目录

- `wrapper/`：Wrapper 的 Gradle 版本、下载地址及启动所需 JAR。
- `gradle-daemon-jvm.properties`：Gradle Daemon 使用的 JVM toolchain 约束和供应商设置。

Wrapper 的发行版版本由 `wrapper/gradle-wrapper.properties` 决定；修改时需确认 Android Gradle Plugin 兼容性和团队的 JDK 配置。
