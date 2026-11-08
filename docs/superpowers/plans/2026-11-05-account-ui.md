# 密码可见性与账号页面 Implementation Plan

> **For agentic workers:** Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** 支持密码显示切换并改善账号页面信息层级。

**Architecture:** 共用 PasswordInput；AccountScreen 负责名片和工作区，OnlineAccountPanel 复用分组卡片提供在线操作，现有 ViewModel 保持不变。

**Tech Stack:** Kotlin / Compose Material3 / Android instrumentation。

**Spec:** docs/superpowers/specs/2026-11-05-account-ui-design.md

## Global Constraints

原生 Kotlin/Compose，不增加依赖；密码不持久化；保留旧 APK；不自动 commit/push。

## Review Focus

- 显示/隐藏不丢失文字，多个密码框独立。
- 初始与重新打开表单时默认隐藏。
- 长名称、长服务器地址、小屏幕可换行滚动。
- 离线工作区不显示在线账号操作。
- 在线操作维持会话绑定和资料版本校验。

## Tasks

- [x] 共用 PasswordInput 并替换登录、改密输入，验证切换和输入保留。
- [x] 提取 AccountScreen，完成名片和分组卡片，保留在线按钮及退出确认。
- [x] 更新版本与说明，构建/lint/JVM/设备验证，核对旧包未被覆盖。

## 执行记录

- 已确认原工作区包含上一任务后端对接的未提交改动，本次原地修改并保留这些改动。
- 本次为可逆 UI 调整，不新增镜像实现的单元测试；增加设备交互验证密码切换和页面导航。
- 设备测试首次受 Espresso / Android 37 隐藏 API 不兼容影响，改为项目既有 UiAutomation 公共接口；随后清除模拟器 System UI 无响应弹窗，3 项测试全部通过（14.074 秒）。
- `assembleDebug :app:testDebugUnitTest :app:lintDebug --offline` 成功；92 项 JVM 测试中 91 通过、1 跳过，lint 0 错误 / 21 警告。
- Faraday 对四个 UI 文件做独立只读审查：无 Critical/Important 问题。登录页和离线账号页设备截图已检查，在线操作保留并完成静态审查，未使用真实账号调用后端。
- `git diff --check` 通过；17 个原有 APK SHA256 全部保持不变。未 commit/push。
- APK：`output/vitiligo-v1.7.1-phone-arm64-debug-20261105-170510-447-1.apk`，47,606,172 字节；版本 1.7.1 / 11、arm64-v8a、minSdk 26。
- SHA256：`FE28E30483BF0D793FE0D9337C2BEF5E43F702B8BE41A52672670D8C5847F169`。
