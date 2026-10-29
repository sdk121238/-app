# 项目目录与文件职责索引

本索引说明 V1 项目中每个可维护目录的用途，并列出主要文件职责。为避免说明文件散落在无法直接解释用途的命名空间路径中，目录内还各自放有 `README.md`；打开相应目录可查看面向该目录的详细说明。

`build/`、`.gradle/`、`.kotlin/` 和 `.idea/` 属于自动生成产物、缓存或 IDE 本地状态，不属于稳定源码目录，因此不为这些目录添加永久说明文件。

## 项目根目录

| 路径 | 用途 |
|---|---|
| `app/` | Android 应用模块；应用源码、资源、模块构建配置及单元测试都在此处。 |
| `docs/` | 功能规格、实施计划、数据格式和项目架构文档。 |
| `gradle/` | Gradle Wrapper 和 Gradle Daemon JVM 配置。 |
| `.superpowers/` | V1 实施过程与进度日志，不参与 APK 构建。 |
| `settings.gradle.kts` | 定义根项目名、`:app` 模块及 Gradle 插件/依赖仓库。 |
| `build.gradle.kts` | 声明项目级插件版本，供应用模块应用。 |
| `gradle.properties` | Gradle JVM 参数、AndroidX 和 Kotlin 构建属性。 |
| `local.properties` | 当前机器的 Android SDK 路径等本地配置；换开发机时应重新配置，不作为通用项目设置。 |
| `gradlew`、`gradlew.bat` | macOS/Linux 与 Windows 的 Gradle Wrapper 启动脚本。 |
| `README.md` | 项目简介、构建方式和目录文档入口。 |

## Android 应用 `app/`

### 构建与源集

| 路径/文件 | 用途 |
|---|---|
| `app/build.gradle.kts` | 应用 ID、SDK、Java/Kotlin 版本、Compose/CameraX/Room/OpenCV 等依赖和打包配置。 |
| `app/src/main/` | 会打包进 Android 应用的 Manifest、Kotlin 源码和资源。 |
| `app/src/test/` | 本机 JVM 单元测试源，不需要手机或模拟器。 |
| `app/src/main/AndroidManifest.xml` | 声明相机权限、Application、启动 Activity、应用标签和主题。 |
| `app/src/main/res/values/styles.xml` | Android 应用主题样式。 |

### 主 Kotlin 包

路径前缀：`app/src/main/java/com/example/vitiligo/`

| 路径/文件 | 用途 |
|---|---|
| `MainActivity.kt` | Compose Activity 入口，初始化主题、导航控制器和页面路由。 |
| `VitiligoApplication.kt` | 应用级依赖容器，初始化 OpenCV，按需提供 Room 数据库和 Repository。 |
| `camera/` | CameraX 拍照流程、图像质量提示、自动 ArUco 检测和比例/颜色校正。 |
| `camera/CameraCapture.kt` | 相机预览、拍照、私有目录保存、复核、病灶轮廓、手动/自动标定、参考肤色采样及保存流程。 |
| `camera/ArUcoCalibration.kt` | 检测 ArUco ID 0、计算 px/mm、透视展开色块区域、采样参考 RGB 并拟合通道修正。 |
| `camera/ImageQuality.kt` | 计算采样曝光和边缘细节指标，输出启发式拍摄质量提示。 |
| `data/` | 数据持久化实现层。UI 与业务流程通过领域接口访问数据。 |
| `data/local/` | Room Entity、DAO、数据库版本及迁移。 |
| `data/local/Entities.kt` | 患者、病灶、采集记录、上传任务表结构和领域模型映射。 |
| `data/local/Daos.kt` | Room 数据读写接口和 Flow 查询。 |
| `data/local/VitiligoDatabase.kt` | Room 数据库注册、版本号和 v1→v2 非破坏迁移。 |
| `data/repository/` | 面向领域 Repository 接口的 Room 实现。 |
| `data/repository/RoomRepositories.kt` | 患者、病灶、采集和待上传数据仓库实现。 |
| `domain/` | 业务语言、领域接口、离线工作流和基础算法，不负责 UI 绘制或 SQL。 |
| `domain/model/Models.kt` | 患者、病灶、标定、RGB/Lab、颜色校正、分析结果、采集和同步模型。 |
| `domain/repository/Contracts.kt` | 数据仓库、质量/分析能力、历史对齐和上传数据源契约。 |
| `domain/repository/OfflineCaptureWorkflow.kt` | 保存原图关联的采集记录并加入本地上传队列；未配置后端时返回明确错误。 |
| `domain/analysis/BasicAnalyzers.kt` | V1 基础尺度、质量、二维面积、Lab 色差及历史对齐实现。 |
| `presentation/` | Jetpack Compose 页面和 ViewModel/UI 状态。 |
| `presentation/HomeScreen.kt` | 首页入口卡片。 |
| `presentation/PatientScreen.kt` | 患者列表及新建患者交互。 |
| `presentation/PatientViewModel.kt` | 患者列表 Flow 状态与新增患者操作。 |
| `presentation/PatientDetailScreen.kt` | 患者病灶列表、病灶操作和采集/历史页面入口。 |
| `presentation/CaptureHistoryScreen.kt` | 采集历史、最近两次数据比较和趋势图。 |
| `presentation/UploadQueueScreen.kt` | 本地待上传或失败队列界面。 |
| `presentation/CalibrationStickerScreen.kt` | 生成 54×28 mm ArUco 标定贴 PDF，并提供打印尺寸提示。 |

### 测试代码

路径前缀：`app/src/test/java/com/example/vitiligo/`

| 路径/文件 | 用途 |
|---|---|
| `BuildSmokeTest.kt` | 最基础的 JVM 测试启动/构建冒烟检查。 |
| `domain/` | 领域模型、映射和离线工作流测试。 |
| `domain/DomainModelTest.kt` | 领域模型相关的基础检查。 |
| `domain/DataMappingTest.kt` | Room Entity 与领域模型的映射检查。 |
| `domain/OfflineWorkflowTest.kt` | 离线保存与上传队列编排检查。 |

## 文档与过程记录

| 路径/文件 | 用途 |
|---|---|
| `docs/v1-data-format.md` | 本地记录字段、算法元数据和将来网络 DTO 扩展约定。 |
| `docs/superpowers/specs/2026-10-22-vitiligo-v1-design.md` | 整体 V1 需求与架构设计。 |
| `docs/superpowers/specs/2026-10-27-aruco-calibration-design.md` | ArUco 贴片几何尺寸、标记编码、灰阶块及验证边界。 |
| `docs/superpowers/plans/2026-10-22-vitiligo-v1.md` | 按阶段拆分的实现计划、文件范围和任务进度。 |
| `.superpowers/sdd/2026-10-22-vitiligo-v1/progress.md` | 实际实施过程、决策记录和构建验证状态。 |

## 常见生成目录

- `app/build/`：应用编译中间产物、报告和 APK；Debug APK 位于 `app/build/outputs/apk/debug/`。
- 根目录 `build/`：根项目的 Gradle 生成产物。
- `.gradle/`：Gradle 下载、缓存和任务状态。
- `.kotlin/`：Kotlin 编译器或 Gradle 插件本地状态。
- `.idea/`：Android Studio 的本机项目配置。上述内容一般不手工编辑，构建工具可能重建或覆盖。
