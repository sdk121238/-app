# docs 项目文档

- `source-comments-and-cleanup.md`：源码目录说明索引、函数中文注释覆盖、编译验证及临时文件清理记录。

- `patient-api11-guide.md`：V1.8的后端API1.1对齐、患者资料扩展、医生查阅、紧凑档案和身体部位选项。

- `backend/`：完整后端接口清单、账号/业务表建议、上传拉取与冲突流程，以及配套 OpenAPI 3.0.3。

- `auth-api-contract.md`：离线登录使用、客户端认证接口、后端 HTTP 合同与多账号上线步骤。

本目录集中保存需求设计、技术决策、实施计划和数据契约说明。文档用于解释为什么这样实现，以及后续扩展时需要遵循的约束。

## 子目录

- `backend-app-integration.md`：V1.7.0真实后端接入范围、USB/局域网联调、账号隔离、同步与冲突恢复。

- `superpowers/`：设计规格与任务计划记录。
- `v1-data-format.md`：V1 本地数据字段和未来后端 DTO 的扩展边界。
- `project-directory-guide.md`：项目全部可维护文件夹的集中导航索引。
- `gallery-import-guide.md`：相册导入入口、标定与分析步骤、本地副本策略及设备验证范围。
- `history-crash-fix-1.5.1.md`：历史页异步数据快照闪退的复现堆栈、修复原理和设备回归结果。
- `camera-preview-guide.md`：扩大取景画面后的工具栏、构图及质控入口和布局验证范围。

功能或数据库结构发生变化时，应同步更新对应规格、计划或数据格式说明，避免文档仍描述旧实现。
