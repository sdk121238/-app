# app/src/androidTest/java/com/example/vitiligo/sync

## 目录维护说明（2026-11-06）

设备测试的 sync 分组，覆盖对应正式模块；测试数据应独立创建并在结束后清理。

当前源码/资源：`CredentialEncryptionDeviceTest.kt`、`P0TransportDeviceTest.kt`、`WorkspaceMigrationDeviceTest.kt`、`WorkspaceSyncDeviceTest.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
