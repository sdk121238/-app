# 后端传输与认证

- `ApiExecutor.kt`：JSON/签名文件传输边界、空正文响应、带状态码/请求ID的安全错误。
- `BackendSettings.kt`：服务器 API 地址存储，只允许退出账号后修改；debug 可使用本地 HTTP。
- `HttpApiTransport.kt`：平台 HTTP 实现，PATCH 发送 Merge Patch，204 不解析 JSON，签名 URL 不附 Bearer，限制大小与重定向。
- `RemoteAuthCore.kt`：真实登录、串行令牌轮换、刷新恢复标记、会话绑定请求和公开账号状态。刷新结果不确定时要求重新登录，不重放可能已使用的旧令牌。
- `EncryptedCredentialStore.kt`：使用 Android Keystore 的 AES-GCM 加密双令牌和资料摘要，按服务器隔离；不保存密码。
- `ConnectedAuthRepository.kt`：Android 装配层，连接离线入口、服务器设置与认证核心。

账号权限以服务端返回为准；API1.1支持 PATIENT 和 HOSPITAL_STAFF，未知或访客角色不能作为线上认证角色。两类账号个人同步仍只包含拥有的病例，医生全库查阅另行调用在线接口。

## 目录维护说明（2026-11-06）

后端传输与认证：HTTP、会话绑定、加密凭据、令牌轮换及接口错误转换。

当前源码/资源：`ApiExecutor.kt`、`BackendSettings.kt`、`ConnectedAuthRepository.kt`、`EncryptedCredentialStore.kt`、`HttpApiTransport.kt`、`RemoteAuthCore.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
