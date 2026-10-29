# 测试中的 domain 包

该目录验证领域对象及其关键持久化/工作流边界，尽量保持测试快速、可重复。

## 文件

- `DomainModelTest.kt`：领域模型的基本构造和状态约束检查。
- `DataMappingTest.kt`：Room Entity 与领域对象映射的往返行为检查。
- `OfflineWorkflowTest.kt`：离线采集记录保存及上传队列编排检查。

领域规则调整后，应同步维护这里的边界条件与失败场景。测试数据不应包含真实患者信息。
