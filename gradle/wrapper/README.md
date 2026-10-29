# gradle/wrapper Gradle Wrapper

该目录包含项目自带的 Gradle Wrapper 配置和启动器库。根目录的 `gradlew` 与 `gradlew.bat` 会读取这些文件并启动指定 Gradle 版本。

## 文件

- `gradle-wrapper.properties`：发行版 URL、下载超时与缓存位置配置；当前使用镜像发行版地址。
- `gradle-wrapper.jar`：Wrapper Java 启动器，通常由 Gradle Wrapper 任务生成，不手动改写。

首次运行需要能访问配置中的发行版地址，或已有对应缓存。依赖下载、JDK 配置和 Android SDK 配置是不同的环节。
