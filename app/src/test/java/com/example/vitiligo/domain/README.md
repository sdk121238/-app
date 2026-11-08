# 测试中的 domain 包

该目录验证领域对象及其关键持久化/工作流边界，尽量保持测试快速、可重复。

## 文件

- `DomainModelTest.kt`：领域模型的基本构造和状态约束检查。
- `DataMappingTest.kt`：Room Entity 与领域对象映射的往返行为检查。
- `OfflineWorkflowTest.kt`：离线采集记录保存及上传队列编排检查。

领域规则调整后，应同步维护这里的边界条件与失败场景。测试数据不应包含真实患者信息。

## 目录维护说明（2026-11-06）

JVM 单元测试的 domain 分组，覆盖对应正式模块；测试数据应独立创建并在结束后清理。

当前源码/资源：`AnnotationMigrationTest.kt`、`AnnotationPersistenceTest.kt`、`ContourGeometryTest.kt`、`DataMappingTest.kt`、`DomainModelTest.kt`、`EditorDraftSnapshotTest.kt`、`OfflineWorkflowTest.kt`、`PatientDetailsTest.kt`、`RegionMaskTest.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
