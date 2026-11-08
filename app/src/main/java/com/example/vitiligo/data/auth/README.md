# auth：离线身份存储

- `OfflineAuthRepository.kt`：串行登录/退出，先持久化再通知 UI；不联网，不校验密码，不赋予权限。
- `PreferencesOfflineSessionStore.kt`：保存会话 ID、公开账号、离线角色与创建时间；损坏时回到登录，写入失败可重试。线上令牌禁止使用此存储。

未来新增远端 Repository 时在 Application 注入，需要单独设计 Keystore 令牌保护与多用户数据分区。当前 Room 共用，不按离线称呼划分归属。

## 目录维护说明（2026-11-06）

身份与会话相关实现：区分离线摘要和服务器身份，不把界面角色提示当作授权依据。

当前源码/资源：`OfflineAuthRepository.kt`、`PreferencesOfflineSessionStore.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
