# presentation：Compose 用户界面

本包承载 Android UI、页面状态和用户交互。Compose 页面通过回调或 ViewModel 驱动导航与数据变化，尽量不直接操作 Room DAO。

## 文件

- `HomeScreen.kt`：首页采集主入口、真实患者/待同步数量及功能卡片。
- `PatientScreen.kt`：患者搜索、创建弹窗、档案卡片和永久删除确认。
- `PatientViewModel.kt`：观察患者数据并提供新增患者操作。
- `CreationUiState.kt`：患者/病灶创建操作的进度、错误和成功通知，配合 ViewModel 跨旋转保留状态。
- `PatientDetailScreen.kt`：患者下病灶管理，以及进入采集或历史页面的入口；包含病灶页面状态逻辑。
- `CaptureHistoryScreen.kt`：历史采集列表、最近记录比较和趋势图。
- `HistoricalAlignmentPanel.kt`：按需加载最近两张原图，调用可替换配准模块，展示质量拒绝原因与透明度叠加。
- `UploadQueueScreen.kt`：本地待上传任务的展示入口。
- `CalibrationStickerScreen.kt`：调用 OpenCV 生成 ArUco 标记，并用 Android PDF API 输出标定贴打印页。
- `theme/`：统一的浅色紫色主题、文字层级和控件圆角。
- `components/`：共享矢量图标、标题、说明、指标卡片和空状态，不操作业务数据。

跨页面导航集中在根包 `MainActivity.kt`。页面文案需区分本地保存、待上传和真正同步完成等状态。
