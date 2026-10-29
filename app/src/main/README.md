# app/src/main 正式应用源

本目录中的内容会参与 Android 应用编译和安装包打包。

## 子目录

- `java/`：Kotlin/Java 源码。虽然目录名为 `java`，本项目的业务实现主要使用 Kotlin。
- `res/`：Android XML、主题等资源。

## 文件

- `AndroidManifest.xml`：声明应用权限、Application 类、启动 Activity、启动入口和主题。相机功能所需权限在这里声明。

应用启动链路是 Manifest → `VitiligoApplication` 初始化依赖 → `MainActivity` 建立 Compose 内容和导航。
