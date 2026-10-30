# Skinopathy 风格原生 UI 改版实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 将已确认预览转为真实 Compose 界面并交付可覆盖安装的 APK。

**Architecture:** 统一 Material 3 主题与共享图标、标题、状态卡片。MainActivity 管理顶层导航，原 Repository/ViewModel 驱动列表和结果，CameraCapture 保留采集逻辑。

**Tech Stack:** Kotlin、Compose、Material 3、Room、CameraX、Orbbec。

**Spec:** docs/superpowers/specs/2026-10-30-skinopathy-ui-design.md

## Global Constraints

- 原生 Kotlin/Compose，不引入 WebView 或新的 UI 依赖。
- 数据库不迁移；首页统计必须来自真实 Flow，不能放入设计稿示例数据。
- 删除患者沿用确认对话框和现有事务逻辑；拍照前独立选择相机。
- 主色 #7154B3，背景 #FAF9FC；点击区域至少 48dp；页面适配系统栏。
- 用户已授权自主完成，不重复请求方案或执行许可；直接在当前用户指定项目目录开发并保留全部现有未跟踪文件。

## Review Focus

- 空患者/空病灶/无历史时显示可操作引导，而非示例结果。
- 小屏和字体放大时页面与操作可滚动，拍摄按钮不被导航遮挡。
- 切换顶层导航不重复堆栈，采集和复核隐藏底栏，返回到正确的患者/病灶。
- 删除患者搜索过滤后仍使用稳定 patientId；不改变其他患者数据。
- 预览及图像点选坐标逻辑不改动，USB 权限和相机生命周期不回归。

## Task 1：主题、组件与全局导航

Files: 新建 presentation/theme/VitiligoTheme.kt 与 presentation/components/UiComponents.kt；修改 MainActivity.kt。
Interfaces: VitiligoTheme(content)、PageHeading(title, subtitle, onBack?)、AppGlyph(kind, modifier, tint)、InfoCard(title, description)、EmptyState(title, description)；原页面通过默认 onBack 参数保持兼容。
- [x] 实现固定浅色配色、圆角、中文排版及 Canvas 矢量图标，Scaffold 管理系统栏与底栏。
- [x] 原有路由全部保留，拍摄页不显示底部导航（代码审查与构建确认，未实机点击验证）。

## Task 2：首页、患者和病灶管理

Files: HomeScreen.kt、PatientScreen.kt、PatientDetailScreen.kt。
Interfaces: HomeScreen 保留原三个导航回调；PatientScreen 与 PatientDetailScreen 增加可选 onBack 回调。
- [x] 首页绑定患者与待同步任务真实数量，主入口进入患者/病灶流程。
- [x] 患者搜索、创建弹窗、空状态和卡片；保留删除确认和错误提示。
- [x] 病灶创建弹窗、患者标题与独立的采集/历史按钮。

## Task 3：采集与结果页面

Files: CameraCapture.kt、CaptureHistoryScreen.kt、UploadQueueScreen.kt、CalibrationStickerScreen.kt。
- [x] 设备选择、复核、保存反馈采用共享视觉；视觉算法、坐标和拍摄门控不变。
- [x] 历史改为单一 LazyColumn，避免上方摘要挤压记录；提供真实结果卡片与趋势。
- [x] 任务状态中文化、标定贴说明卡片化，完整保留打印流程。

## Task 4：验证和交付

- [x] assembleDebug、:app:testDebugUnitTest、:app:lintDebug 通过；补充创建操作回归测试，共 10 项通过。
- [x] 独立 reviewer 审查导航、空状态、删除和相机生命周期变更；发现的问题已修正。
- [x] 未执行真机/模拟器 UI 测试与 Gemini USB 实测；本地系统镜像为 x86_64，交付 APK 为 arm64。
- [x] APK 已复制到 output/vitiligo-v1-ui-refresh.apk；大小 70,394,244 字节（67.13 MiB），两份 APK 的 SHA-256 相同，文档已补充。

## 执行记录

Ruling: 当前改动主要为可逆的 Compose 视觉和布局，遵循开发者要求不添加镜像实现的低价值测试；使用现有业务测试、编译、lint 和独立审查验证。
Ruling: 用户已授权在现有项目自主完成，直接在当前工作区实施，避免复制包含大型原生库及未跟踪 SDK 的完整项目。

Task 1: complete — 统一主题、矢量图标、安全区和底部导航；顶层跳转只 popUpTo(home) + launchSingleTop，不恢复刚弹出的详情栈。
Task 2: complete — 患者/病灶创建由 ViewModel 持有操作状态，Activity 旋转不会取消创建；失败重试使用稳定 ID。新测试验证无界面收集者时继续写入、拒绝重复点击、患者和病灶重试主键稳定。
Task 3: complete — 保留实际采集与标定，复核期间保存失败可以重试；同一张照片重试复用采集 ID。历史原图异步缩小解码但不修改磁盘原图。
Task 4: complete — 构建及 lint 成功（0 错误、9 警告）；最终单元测试 10/10 通过。初次 lint 发现缺失 CameraX TransformExperimental 接受声明和可选摄像头硬件声明，已补充，未屏蔽检查。

Ruling: 为审查发现的真实并发写入风险增加 kotlinx-coroutines-test:1.9.0，仅 testImplementation，不进入 APK；不为外观写镜像测试。
Ruling: 不执行合并、推送、SDK 清理或卸载；交付用户指定工作区与覆盖安装 APK。

APK: versionCode 2 / versionName 1.1.0 / com.example.vitiligo。
SHA-256: BBEC60BCBDC0CF8BC59FB8D1EF2C58EC6F71C5E94454BAF2F1363BB97A1C4B5F。
新旧包签名证书 SHA-256 均为 ac38e47e91966bf0861d9822f8598d1cf4a394db590e236427c7b4e382477505，支持覆盖安装。
