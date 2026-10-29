# presentation：Compose 用户界面

本包承载 Android UI、页面状态和用户交互。Compose 页面通过回调或 ViewModel 驱动导航与数据变化，尽量不直接操作 Room DAO。

## 文件

- `HomeScreen.kt`：首页功能导航卡片。
- `PatientScreen.kt`：患者列表和新建入口。
- `PatientViewModel.kt`：观察患者数据并提供新增患者操作。
- `PatientDetailScreen.kt`：患者下病灶管理，以及进入采集或历史页面的入口；包含病灶页面状态逻辑。
- `CaptureHistoryScreen.kt`：历史采集列表、最近记录比较和趋势图。
- `UploadQueueScreen.kt`：本地待上传任务的展示入口。
- `CalibrationStickerScreen.kt`：调用 OpenCV 生成 ArUco 标记，并用 Android PDF API 输出标定贴打印页。

跨页面导航集中在根包 `MainActivity.kt`。页面文案需区分本地保存、待上传和真正同步完成等状态。
