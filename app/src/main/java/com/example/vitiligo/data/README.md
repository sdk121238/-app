# data：数据实现层

本包实现领域层要求的数据存取，当前本地实现基于 Room。数据层负责把领域对象映射到持久化格式，并提供离线可用的数据源。

## 子目录

- `local/`：数据库表、DAO、Room 数据库和映射函数。
- `repository/`：Repository 接口的 Room 实现。
- `auth/`：旧离线身份摘要，供独立离线工作区使用，不保存真实令牌。
- `remote/`：真实认证、加密令牌、会话绑定HTTP、签名图片传输和服务器地址。
- `sync/`：后端P0 DTO/路由、按账号隔离的工作区、持久上传/拉取、版本与冲突恢复。

领域接口定义在 `domain/repository`。UI 和业务流程依赖接口，不应依赖具体 DAO。更换或增加后端时，应在数据层增加实现并保持本地记录和待同步状态的语义一致。

## 目录维护说明（2026-11-06）

数据实现层：本地持久化、认证传输、个人工作区同步；不在界面中实现网络或数据库协议。

子目录：[auth/](auth/README.md)、[local/](local/README.md)、[remote/](remote/README.md)、[repository/](repository/README.md)、[sync/](sync/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
