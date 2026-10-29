# domain/repository：领域契约与工作流

此目录声明领域层需要的数据存取和分析能力，不绑定 Room、HTTP 或界面框架。实现类位于数据层或相机/分析实现所在包。

## 文件

- `Contracts.kt`：患者、病灶、采集和队列 Repository，以及标定、质量检查、病灶分析、历史对齐和上传数据源接口；同时定义质量与对齐结果结构。
- `OfflineCaptureWorkflow.kt`：校验并保存采集记录，再排入本地待上传队列；`NoOpOfflineUploadDataSource` 在没有后端时明确返回未配置错误。

加入后端时，网络 API 应实现上传契约，队列还应定义重试、幂等、认证和失败状态处理；仅有本地队列并不代表已经完成远程上传。
