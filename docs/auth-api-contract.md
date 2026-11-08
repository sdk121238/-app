# 认证接口与离线登录（V1.6.0）

> 本文保留V1.6.0离线阶段的设计记录。V1.7.0已接入后端真实认证，当前用法及个人工作区范围请看 [后端联调说明](backend-app-integration.md)。下面“当前操作”描述的是旧版本，不是V1.7.0现状。

依据原始开发文档的统一客户端要求，患者/医院端复用 Patient、Lesion、Capture 数据。以下是**待后端实现的建议 v1 合同**，不是已有服务器。当前 App 没有认证网络请求。

## 当前操作

首次启动显示登录页。可填写账号、选择患者或医院工作人员，密码可留空，点击“离线进入”；也可“直接离线使用”。顶部说明身份未经验证。会话摘要在本机保存，重启恢复；底部“我的”显示账号、角色、模式和退出登录。退出只清除离线身份，不删除病例/照片；重新进入使用同一份本机工作区，**没有账号之间的数据隔离或真实医院权限**。

原需求没有指定手机号、验证码、注册、OAuth 提供方或具体权限列表，因此没有伪造这些服务。密码只参与本次方法调用，不保存、不发送、不输出日志。UI 不显示或生成模拟 token。

## Kotlin 替换点

- `domain/auth/AuthContracts.kt`：`AuthRepository` 为 UI 边界，提供 session、login、continueOffline、logout、refreshSession；`AuthenticationApi` 为未来 HTTPS 适配器的 login、refresh、logout、me 方法。
- `data/auth/OfflineAuthRepository.kt`：当前离线实现；`OfflineSessionStore` 只允许保存离线公开身份摘要。
- `data/auth/PreferencesOfflineSessionStore.kt`：当前本机存储，不保存密码、权限或令牌。
- `presentation/auth/AuthScreens.kt`：登录/账号页面及跨旋转的提交状态。
- `VitiligoApplication.auth`：唯一装配点。后端开发后实现远端 Repository 并替换此处，采集与病例页面继续共用原数据模型。

## HTTP 合同

基础路径 `/api/v1`，仅 HTTPS，JSON UTF-8。DTO 字段采用下列 camelCase，枚举采用大写。所有绝对时间为 Unix 毫秒。

| 方法 | 路径 | 请求/凭证 | 返回 |
|---|---|---|---|
| POST | `/auth/login` | `{account, password, requestedRole}` | 200 AuthenticationResponse |
| POST | `/auth/refresh` | `{refreshToken}` | 200 AuthenticationResponse，轮换 refreshToken |
| POST | `/auth/logout` | `{refreshToken}` + Bearer accessToken | 204，无正文；吊销服务端会话/刷新令牌 |
| GET | `/auth/me` | Bearer accessToken | 200 AccountProfile |

登录返回示例（令牌仅为结构占位，不是 App 使用的凭证）：

```json
{
  "profile": {
    "id": "server-user-id",
    "account": "doctor01",
    "displayName": "医生姓名",
    "role": "HOSPITAL_STAFF",
    "organizationId": "hospital-id",
    "permissions": ["case:read", "capture:create", "review:read"]
  },
  "accessToken": "<server-issued-access-token>",
  "refreshToken": "<server-issued-refresh-token>",
  "expiresAt": 1793664000000
}
```

`organizationId` 可空，`permissions` 可为空集合。线上角色以服务端响应为准，客户端 `requestedRole` 只是入口提示，不能决定权限。GUEST 仅指当前本机离线访客，后端应拒绝用它请求已认证身份。权限字符串为对接建议，正式权限矩阵需后端冻结。

统一失败正文：`{"code":"INVALID_CREDENTIALS","message":"账号或密码错误","requestId":"trace-id"}`。建议 400 参数错误，401 INVALID_CREDENTIALS/SESSION_EXPIRED，403 ACCOUNT_DISABLED/权限不足，429 限流，5xx SERVER_ERROR；无网络映射 NETWORK_UNAVAILABLE。不要直接把后端堆栈、SQL、token 或密码交给 UI。

## 后端上线步骤

1. 实现 AuthenticationApi 的 HTTP 数据源；远端 Repository 设置 `offlineMode=false`，在登录后返回 `offline=false` 的 AuthSession，公开会话不包含 token。界面自动切换登录文案与密码提示，不再显示直接离线入口。
2. 新增独立的 Keystore 保护令牌存储；**不得复用当前明文离线摘要偏好文件**。登出必须同时清理令牌及撤销服务端会话；失败/离线撤销策略需与后端约定。
3. 启动时加载凭证并校验/刷新，401 只进行单次串行刷新，轮换令牌后原子保存；刷新失败清除远端会话，回到登录。网络超时与服务器拒绝分开显示。
4. 在网络构建中加入 INTERNET 权限，注入服务地址，禁止把服务端密钥写进 APK。
5. 在服务端实行病例归属、患者关联、医院机构和审核权限；增加本地用户/机构数据分区与旧数据归属确认，再启用真实多账号。当前本机历史数据不能直接认定属于首次登录的账号。
6. 账号注册、验证码、找回密码、注册医院与审核名单需要服务端提供独立合同后再接入。

## 当前版本验证

V1.6.0 / versionCode 9，Room 保持 v4，无数据库迁移或病例删除。构建、52 项 JVM 单元测试和设备测试编译通过；lint 0 错误/17 警告。测试覆盖会话恢复、免密码身份、访客、退出、持久化失败、秘密日志隐藏及退出取消后磁盘/内存一致性。登录与账号页面本轮尚未进行真机验证。
