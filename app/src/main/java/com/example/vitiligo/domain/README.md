# domain：业务规则与应用模型

领域层描述应用认识的患者、病灶、采集记录、分析结果和同步任务，并声明外部能力接口。它不负责 Compose 绘制或 SQL 细节，便于将来替换存储和上传实现。

## 子目录

- `model/`：领域数据类型。
- `repository/`：存取、分析和上传契约，以及离线采集编排。
- `analysis/`：V1 基础算法实现。

修改领域字段时，应同步检查 Room 映射、数据库迁移、UI 展示和数据格式说明。分析结果应携带算法版本与失败原因，避免把不可用结果显示成确定结论。

## 目录维护说明（2026-11-06）

业务领域层：共享模型、Repository 契约、离线工作流及计算规则。

子目录：[analysis/](analysis/README.md)、[auth/](auth/README.md)、[model/](model/README.md)、[repository/](repository/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
