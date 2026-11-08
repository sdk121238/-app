# 界面状态测试

`CreationViewModelTest.kt` 使用 JVM 测试主线程调度器和内存 Repository 验证创建操作的并发保护、无界面订阅时的持续执行，以及数据库可能提交后报错时的稳定主键重试。它不启动相机、不测试屏幕渲染，也不依赖真实患者数据。

## 目录维护说明（2026-11-06）

JVM 单元测试的 presentation 分组，覆盖对应正式模块；测试数据应独立创建并在结束后清理。

当前源码/资源：`CreationViewModelTest.kt`、`DoctorPatientBrowserStateTest.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
