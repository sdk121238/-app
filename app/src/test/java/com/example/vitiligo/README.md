# 应用根包测试

这里放跨领域子模块的基础测试，例如构建冒烟检查和通用应用契约验证。

## 文件与子目录

- `BuildSmokeTest.kt`：确认测试运行器能加载基本应用测试代码。
- `domain/`：领域模型、数据映射和离线工作流相关测试。

测试应检验可观察行为和业务约束；不要依赖本机绝对路径、特定设备型号或不可控的网络服务。

## 目录维护说明（2026-11-06）

JVM 单元测试的 vitiligo 分组，覆盖对应正式模块；测试数据应独立创建并在结束后清理。

当前源码/资源：`BuildSmokeTest.kt`。

子目录：[auth/](auth/README.md)、[camera/](camera/README.md)、[data/](data/README.md)、[domain/](domain/README.md)、[presentation/](presentation/README.md)、[remote/](remote/README.md)、[sync/](sync/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
