# V1.5.1 历史与趋势闪退修复

## 现象与根因

在患者档案选择病灶，点击“查看历史与趋势”时闪退。以两条真实 Room 历史记录和本地 PNG，通过实际导航在隔离模拟器中复现：`NoSuchElementException: List is empty`，堆栈指向 `CaptureHistoryScreen.kt` 原第 65 行的 `chronological.last()`。

`records` 原先使用 Compose 委托 State；LazyColumn 的延迟内容构建会直接读取这个 State。在 Room 发布新数据后，它可能先于父级重组运行：非空判断读取新记录，但父级预先计算的 `chronological` 仍是旧空列表。因此单看源代码里的 `if(records.isEmpty())` 无法保护后续 `last()`。并非照片数量限制、标定或原图损坏。

## 修改

- 在父级明确读取 `recordsState.value`，保存为普通局部 `val records`。摘要、排序、对比选择、趋势和列表项都捕获同一份数据快照。
- 在父级计算 `latest = chronological.lastOrNull()`，空态与摘要共用该结果；延迟 DSL 中不再重新进行记录 State 分支读取和不安全的 `last()`。
- 不修改数据库结构或历史记录，保留相册导入功能；版本 1.5.1，versionCode 7，继续 Android 8+ / arm64。

## 回归与证据

设备测试使用项目目录内的独立 Android API 37 x86_64 模拟器，不使用用户现有 AVD 数据。模拟器 APK 通过临时 Gradle init 脚本构建，仅保存在调试位置；交付包重新使用默认 arm64 配置。

- 修复前同一测试实际触发进程崩溃：`.codex-build/history-repro-device.log` / `history-repro-crash.log`。
- 修复后同一路径通过：`.codex-build/history-fixed-device.log`。
- 扩展设备用例覆盖 0、1、2、3 条记录及页面打开期间清空、重新载入；同时验证相册 PNG 的八种 EXIF 方向。最终结果见 `.codex-build/history-regression-final-device.log`。
- 设备回归采用公开无障碍树遍历及真实按钮点击，不依赖与该新系统不兼容的旧 Espresso 隐藏输入接口。
- 目录中的真实患者数据未被导入测试。测试仅创建和删除自己的随机患者、病灶及缓存图片。

最终手机构建命令：`gradlew.bat assembleDebug :app:testDebugUnitTest :app:lintDebug`。日志 `.codex-build/history-1.5.1-final-build.log`。设备通过不能代替所有品牌手机的实测，但本次已验证原异常在相同用例中由失败变为通过。

最终结果：46 项 JVM 单元测试通过；隔离模拟器 5 项设备测试通过（4 项历史场景 + 1 项八方向图像回归）；lint 0 错误、16 警告。独立只读复核确认混合快照路径消除。临时 AVD 与 x86 复现包已清理，保留日志和测试源代码。

交付 `output/vitiligo-v1.5.1-phone-arm64-debug-20261102-222956-278-1.apk`，约 45.07 MiB。已核对版本号、最低系统与 arm64 架构；调试签名与此前版本一致。原 10 个正式归档 APK 哈希未变化。没有提交或推送 Git。
