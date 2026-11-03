# V1 本地数据格式

V1 使用 Room 保存患者、病灶、采集记录和上传任务。原图只保存于应用私有目录，数据库保存绝对路径或可迁移的应用相对路径，不写入日志。

采集记录至少包含：

- `id`、`lesionId`、`capturedAt`、`deviceModel`、`version`
- 原图路径和 `syncStatus`
- 标定贴视觉码、毫米尺寸、像素尺度和 QC 分数
- 2D 投影面积、Lab 颜色、综合色差、算法版本
- 分析失败时的 `failureReason`

后端接入时需要远端 DTO、认证上下文、服务端 revision、数据分区和同步迁移。当前优先保留本机 UUID 作为远端资源 ID，不强制新增另一份 remoteId。认证通过 AuthenticationApi/AuthRepository 适配；患者、病灶和采集通过各自 Repository 适配；UploadDataSource 负责上传入口，拉取/游标还需同步服务。并非只替换 UploadDataSource 就完成全部联网能力。

完整字段映射、账号存储、文件上传和增量拉取合同见 [后端接口与数据设计](backend/README.md) 和 [逐项接口清单](backend/api-catalog.md)。服务端 revision/contentRevision 与当前本地 version 含义不同，不可混用。
