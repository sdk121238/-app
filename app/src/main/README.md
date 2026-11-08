# app/src/main 正式应用源

本目录中的内容会参与 Android 应用编译和安装包打包。

## 子目录

- `java/`：Kotlin/Java 源码。虽然目录名为 `java`，本项目的业务实现主要使用 Kotlin。
- `res/`：Android XML、主题等资源。

## 文件

- `AndroidManifest.xml`：声明应用权限、Application 类、启动 Activity、启动入口和主题。相机功能所需权限在这里声明。

应用启动链路是 Manifest → `VitiligoApplication` 初始化依赖 → `MainActivity` 建立 Compose 内容和导航。

## 目录维护说明（2026-11-06）

正式应用源集：清单、原生 Kotlin 实现和 Android 资源随应用一起编译。

当前源码/资源：`AndroidManifest.xml`。

子目录：[java/](java/README.md)、[res/](res/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
