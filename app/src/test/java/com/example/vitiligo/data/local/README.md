# app/src/test/java/com/example/vitiligo/data/local

## 目录维护说明（2026-11-06）

JVM 单元测试的 local 分组，覆盖对应正式模块；测试数据应独立创建并在结束后清理。

当前源码/资源：`CaptureDraftPhotoSafetyJvmTest.kt`、`CaptureDraftRecordConsistencyJvmTest.kt`、`CaptureDraftV4MigrationContractTest.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
