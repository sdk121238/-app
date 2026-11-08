# Backend Alignment Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans or superpowers:subagent-driven-development to implement this plan task-by-task.

**Goal:** 将离线原生 App 接入后端已开放的个人工作区 P0 接口。

**Architecture:** Gson DTO/HttpURLConnection 协议层、加密令牌认证、按账号分区 Room、本地优先同步和签名图片传输。

**Tech Stack:** Kotlin、Compose、Room、协程、Gson、Android Keystore。

**Spec:** docs/superpowers/specs/2026-11-05-backend-alignment-design.md

## Global Constraints

- 保留旧离线数据和所有旧 APK；不自动导入归属；不提交或推送。
- 仅使用后端 P0，SINGLE JPEG/PNG；35 个路由，任务查询当前404。
- JSON直接资源、204不解析；PATCH merge-patch；If-Match保留引号；时间毫秒。

## Review Focus

- 轮换 refreshToken 并发及注销后请求不能复活旧会话。
- 服务端地址/账号改变时必须隔离数据库、缓存、队列、游标。
- 上传超时重试复用幂等键与正文，签名请求不泄露 Bearer。
- 空分析/未知 referenceOnly 不补0或假造QC。
- 快照/墓碑/410与本地未上传记录共存，不静默覆盖。

### Task 1: 网络、认证与协议适配
- [x] 先写真实本机 HTTP 测试并验证失败。
- [x] 实现协议请求、错误映射、35路由适配和串行刷新、Keystore令牌保存。
- [x] 执行认证和协议测试。

### Task 2: 本地工作区与同步
- [x] 写字段映射、幂等操作和分页/冲突的失败测试。
- [x] 新增 Room 同步元数据、迁移与账号独立容器。
- [x] 实现患者/病灶/采集上传、签名下载、快照与增量应用。

### Task 3: 页面和交付
- [x] 接入服务器地址、真实登录/访客、资料与改密、同步状态/重试。
- [x] 校对个人工作区能力和本地删除联动。
- [x] 完整 JVM、lint、设备测试编译与构建；独立审查并修正。
- [x] 保留版本 APK，更新联调说明，说明实际验证范围。

## 完成证据（2026-11-05）

最终构建日志 `.codex-build/backend-final-arm64.log`：assembleDebug、完整JVM、lint、AndroidTest编译通过。92项JVM：91通过、1项桌面JDK不支持PATCH的测试跳过；Android实际PATCH已在设备上覆盖。15项新增设备测试通过，原有历史/图库5项通过。Room4→5和Keystore使用真实设备实现验证。真实后端仅健康UP已验证，业务登录需专用凭据。

独立审查提出的重试、增量墓碑、备份、账号绑定、轮换持久化与可选字段问题已修正并增加回归。历史测试另修正为选择可点击的精确文字并等待Compose节点稳定；模拟器System UI弹窗已识别清除，没有据此修改生产逻辑。

APK：`output/vitiligo-v1.7.0-phone-arm64-debug-20261105-161347-209-1.apk`，versionCode10，47,589,788字节；原16个APK哈希不变。未commit/push。
