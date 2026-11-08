# data/local：Room 本地数据库

这里定义离线保存所需的表结构、查询和领域对象映射。患者、病灶、采集记录及上传任务都以 Room 实体保存在设备本地；图片文件存放在应用私有目录，数据库记录其路径。

## 文件

- `CaptureDraftEntity.kt`：未完成照片、编辑状态、参考照片标记及草稿 DAO。
- `CaptureDraftRecords.kt`：草稿完成为历史记录时的校验与映射，参考照片不允许输出定量结果。
- `CapturePhotoFiles.kt`：限制私有目录与检查共享引用，避免删除仍被其他记录使用的照片。

- `Entities.kt`：四类表实体，以及 Entity 与领域模型之间的转换。新增字段时需考虑旧数据的默认值和序列化兼容。
- `Daos.kt`：Room 查询、插入和状态更新接口；Flow 查询用于向界面持续推送列表更新。
- `VitiligoDatabase.kt`：注册 Entity、设置 schema 版本并声明迁移。数据库升级应编写明确迁移，不使用清库式迁移丢弃用户记录。
- `SyncEntities.kt`：V1.7.0新增服务器资源版本/原始JSON、持久请求和幂等键、游标与冲突备份附表。Room v5 的4→5迁移保留所有旧数据，采集新增未知来源/QC等字段。

Room 编译器通过 KSP 生成 DAO 实现。不要直接编辑生成代码；修改实体、DAO 或迁移后由 Gradle 重新生成和编译。

V1.8 使用 Room v6，5→6迁移新增患者电话、性别、出生年月和主治医生ID四个可空字段，从旧完整生日回填年月；年龄实时计算，医生名称与可用状态仅用于读取展示，不固化在患者表中。

## 目录维护说明（2026-11-06）

Room 持久化与映射：数据库实体、DAO、非破坏式迁移和草稿/照片引用安全。

当前源码/资源：`CaptureDraftEntity.kt`、`CaptureDraftRecords.kt`、`CapturePhotoFiles.kt`、`Daos.kt`、`Entities.kt`、`SyncEntities.kt`、`VitiligoDatabase.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
