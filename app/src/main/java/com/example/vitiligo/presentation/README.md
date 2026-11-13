# presentation：Compose 用户界面

本包承载 Android UI、页面状态和用户交互。Compose 页面通过回调或 ViewModel 驱动导航与数据变化，尽量不直接操作 Room DAO。

## 文件

- `DoctorPatientBrowser.kt`：今日随访、当日计数、同步状态和拍摄指导，另有受权限限制的在线只读病例浏览。
- `PatientScreen.kt`：患者搜索、医院病历号及系统编号、逾期优先排序、编辑和归档；医生账号另有在线查阅入口。
- `PatientFormDialog.kt`：新建/编辑资料、性别与出生年月输入、有效医生目录的搜索选择和分页。
- `PatientViewModel.kt`：观察患者数据，校验并新增/编辑患者；失败重试保留主键。
- `DoctorPatientBrowserState.kt`：只读浏览的层级、筛选、游标分页、错误重试与过期请求屏蔽，按会话检查访问。
- `CreationUiState.kt`：患者/病灶创建操作的进度、错误和成功通知，配合 ViewModel 跨旋转保留状态。
- `PatientDetailScreen.kt`：患者下病灶管理、身体部位预设与可编辑输入，以及采集或历史页面入口。
- `CaptureHistoryScreen.kt`：历史采集列表、最近记录比较和趋势图。
- `ClinicRecordsScreen.kt`：已完成拍摄按时间或病灶分组，显示身份、缩略图、标准面积和质控状态。
- `ClinicRecordsState.kt`：只比较同病灶可用的标准采集，并区分参考照、质控失败与未执行检查。
- `HistoricalAlignmentPanel.kt`：按需加载最近两张原图，调用可替换配准模块，展示质量拒绝原因与透明度叠加。
- `UploadQueueScreen.kt`：本地待上传任务的展示入口。
- `CalibrationStickerScreen.kt`：调用 OpenCV 生成 ArUco 标记，并用 Android PDF API 输出标定贴打印页。
- `theme/`：统一的浅色紫色主题、文字层级和控件圆角。
- `components/`：共享矢量图标、标题、说明、指标卡片和空状态，不操作业务数据。

跨页面导航集中在根包 `MainActivity.kt`。页面文案需区分本地保存、待上传和真正同步完成等状态。

## 目录维护说明（2026-11-06）

原生 Compose 界面与页面状态：负责展示、交互和导航回调，调用数据或算法接口完成工作。

当前源码/资源：`CalibrationStickerScreen.kt`、`CaptureHistoryScreen.kt`、`CreationUiState.kt`、`DoctorPatientBrowser.kt`、`DoctorPatientBrowserState.kt`、`DraftsScreen.kt`、`HistoricalAlignmentPanel.kt`、`ClinicRecordsScreen.kt`、`PatientDetailScreen.kt`、`PatientFormDialog.kt`、`PatientScreen.kt`、`PatientViewModel.kt`、`UploadQueueScreen.kt`。

子目录：[auth/](auth/README.md)、[components/](components/README.md)、[theme/](theme/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
