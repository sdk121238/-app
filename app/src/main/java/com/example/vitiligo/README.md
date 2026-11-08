# 应用根包 `com.example.vitiligo`

这是应用 Kotlin 代码的根包。应用入口、Application 初始化和按职责拆分的功能子包都从这里开始。

## 本目录文件

- `MainActivity.kt`：Compose 主 Activity，设置主题、NavController 和页面路由。
- `VitiligoApplication.kt`：初始化 OpenCV 并按需创建 Room 数据库与数据 Repository。

## 子目录

- `camera/`：CameraX 拍摄、图像质量检查和 ArUco 标定。
- `data/`：Room 实体、DAO 和 Repository 的数据库实现。
- `domain/`：业务模型、接口、离线工作流和基础分析逻辑。
- `presentation/`：Compose 页面、页面状态和用户交互。

页面层不应直接拼接 SQL；数据访问经 Repository 接口和 Room 实现完成。

## 目录维护说明（2026-11-06）

应用包根目录：根据子包划分入口、界面、业务规则与数据实现。

当前源码/资源：`MainActivity.kt`、`VitiligoApplication.kt`。

子目录：[algorithms/](algorithms/README.md)、[camera/](camera/README.md)、[data/](data/README.md)、[domain/](domain/README.md)、[presentation/](presentation/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
