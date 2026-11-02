# data/repository：Repository 本地实现

本目录将 `domain/repository` 声明的存取接口接到 Room DAO。它把数据库 Entity 转换为领域对象，并把保存、列表观察等操作委托给 DAO。

## 文件

- `CaptureDraftService.kt`：草稿登记、编辑保存、仅照片记录及完成采集的事务边界；完成时原子写入记录与任务并移除草稿。

- `RoomRepositories.kt`：患者、病灶、采集记录和上传队列 Repository 的 Room 实现。
- `PatientDeletionService.kt`：在 Room 事务内删除患者及关联记录，提交后清理受目录限制的关联照片，并向界面报告文件清理失败数量。

这里适合实现数据源组合、映射和持久化策略，不适合放 Compose 状态或纯图像算法。需要真实网络后端时，可增加网络数据源并由 Repository 协调本地缓存与远端同步。
