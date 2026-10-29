# V1 本地数据格式

V1 使用 Room 保存患者、病灶、采集记录和上传任务。原图只保存于应用私有目录，数据库保存绝对路径或可迁移的应用相对路径，不写入日志。

采集记录至少包含：

- `id`、`lesionId`、`capturedAt`、`deviceModel`、`version`
- 原图路径和 `syncStatus`
- 标定贴视觉码、毫米尺寸、像素尺度和 QC 分数
- 2D 投影面积、Lab 颜色、综合色差、算法版本
- 分析失败时的 `failureReason`

后端接入时可在 DTO 中新增 `remoteId`、`updatedAt`、认证上下文和冲突版本，不改变本地领域模型或采集 UI。`UploadDataSource` 是网络实现的唯一替换点。
