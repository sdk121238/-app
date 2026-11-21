# 共享本地数据格式

Room 数据库版本为 9，实体、映射与迁移位于 data/local/。照片保存于应用私有目录，数据库引用原图路径，结果与原图分别保存。

斑斓包名 com.example.vitiligo.banlan。内部空间使用 banlan-local，数据库为 vitiligo-banlan-local.db，照片在应用 files/workspaces/banlan-local/captures/。小斑点复用 Lesion，名字存于 note，本机占位所有者为 banlan-local-owner。普通用户页面使用小斑点等词汇。个人备注和提醒分别保存在本机偏好存储。

拍摄记录包含 UUID、小斑点标识、拍摄时间、图像路径、设备、原图轮廓与尺寸、标定与颜色修正、分析有效性和失败原因。面积内部单位 mm²，界面单位 cm²。

metadataJson.banlanCaptureType 区分 MEASURED 和 APPEARANCE_ONLY；测量保留 calibrationVersion、算法版本和门控信息。记录类型、图像来源和版本决定是否可比较；旧记录缺失质检信息时不补造标准测量属性。

斑斓本机记录为 LOCAL_ONLY，不进入医生版的网络上传队列。ZIP 导出将照片引用改为归档内的相对路径，附照片、草稿、备注和提醒设置。

原随访版的 ConnectedAuthRepository、ApiExecutor 与 WorkspaceSync 负责认证、上传和拉取，账号隔离及合同见 [联调说明](backend-app-integration.md) 和 [接口清单](backend/api-catalog.md)。服务端 revision 与本地 version 含义不同。数据库迁移继续支持已有数据，不能按文件年龄删除迁移或共享实体。
