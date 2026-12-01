# Android 应用与共享代码

app/build.gradle.kts 定义三种构建变体。banlanDebug 是斑斓，debug 和 release 是原随访版。斑斓通过独立包名与医生版隔离数据。

## 入口

源码前缀为 src/main/java/com/example/vitiligo/。

| 位置 | 作用 |
| --- | --- |
| MainActivity.kt | 按构建配置挂载斑斓或原随访导航 |
| VitiligoApplication.kt | 初始化 OpenCV，装配算法与各自的数据空间 |
| presentation/banlan/ | 斑斓页面、导航、提醒、资料与数据管理 |
| presentation/ | 原随访页面及共享的历史图、对齐、打印和报告组件 |
| camera/ | CameraX、实时质检、参数锁定、草稿和两版照片复核 |
| algorithms/ | 可替换的识别、分割、测量及 ORB/RANSAC 对齐 |
| domain/ | 公共数据模型、测量规则与仓库接口 |
| data/local/ | Room 表、DAO、序列化和数据库迁移 |
| data/repository/ | 草稿、归档、删除和 Room 仓库 |
| data/remote/、data/sync/ | 原随访账号认证和同步实现 |
| src/banlanDebug/ | 斑斓专用清单、图标和提醒 receiver 声明 |
| src/debug/ | 原随访调试网络配置 |
| src/test/ | JVM 规则与回归测试 |
| src/androidTest/ | 原生相机、OpenCV、持久化和页面流程验证 |

## 复用约定

斑斓复用 CaptureSessionScreen，显式传入 banlanWorkspace，避免进入医生账号的数据空间。DoctorCaseReport.kt 的报告引擎支持消费版文案、本机导出和逐张照片页；CaptureHistoryScreen.kt 的 TrendChart 被两版复用，斑斓传入真实日期；HistoricalAlignmentPanel.kt 共享图像对齐，按消费版参数切换文案；CalibrationStickerScreen.kt 共享实际尺寸 PDF 打印。

当前数据库版本为 9。历史迁移用于读取已经安装的应用数据。修改公共算法时同时验证两版，数据结果保留算法、标定版本与原图坐标。只记录外观的照片不进入定量曲线。
