# 源码注释与目录导航

本次为维护性整理，不修改业务行为或发布版本。函数前的中文注释说明用途，原有算法、认证、同步和数据保存逻辑保持不变。

## 如何阅读

- 从 `app/src/main/java/com/example/vitiligo/` 的入口与分层说明开始；目录 README 列出职责、当前文件和子目录。
- 具体函数优先查看声明前的中文注释；包含公开接口、override、私有和局部帮助函数，以及测试中的验证场景和数据准备。
- `test/` 为 JVM 测试，`androidTest/` 为真机/模拟器测试，两者都不会进入正式 APK。
- 资源类型目录的说明名为 `.README.md`，避免当作 Android 资源编译；已通过 AAPT2 资源编译检查。

## 源码目录说明入口

| 目录 | 说明 |
|---|---|
| `app/src` | [目录说明](../app/src/README.md) |
| `app/src/androidTest` | [目录说明](../app/src/androidTest/README.md) |
| `app/src/androidTest/java` | [目录说明](../app/src/androidTest/java/README.md) |
| `app/src/androidTest/java/com` | [目录说明](../app/src/androidTest/java/com/README.md) |
| `app/src/androidTest/java/com/example` | [目录说明](../app/src/androidTest/java/com/example/README.md) |
| `app/src/androidTest/java/com/example/vitiligo` | [目录说明](../app/src/androidTest/java/com/example/vitiligo/README.md) |
| `app/src/androidTest/java/com/example/vitiligo/camera` | [目录说明](../app/src/androidTest/java/com/example/vitiligo/camera/README.md) |
| `app/src/androidTest/java/com/example/vitiligo/presentation` | [目录说明](../app/src/androidTest/java/com/example/vitiligo/presentation/README.md) |
| `app/src/androidTest/java/com/example/vitiligo/sync` | [目录说明](../app/src/androidTest/java/com/example/vitiligo/sync/README.md) |
| `app/src/debug` | [目录说明](../app/src/debug/README.md) |
| `app/src/main` | [目录说明](../app/src/main/README.md) |
| `app/src/main/java` | [目录说明](../app/src/main/java/README.md) |
| `app/src/main/java/com` | [目录说明](../app/src/main/java/com/README.md) |
| `app/src/main/java/com/example` | [目录说明](../app/src/main/java/com/example/README.md) |
| `app/src/main/java/com/example/vitiligo` | [目录说明](../app/src/main/java/com/example/vitiligo/README.md) |
| `app/src/main/java/com/example/vitiligo/algorithms` | [目录说明](../app/src/main/java/com/example/vitiligo/algorithms/README.md) |
| `app/src/main/java/com/example/vitiligo/camera` | [目录说明](../app/src/main/java/com/example/vitiligo/camera/README.md) |
| `app/src/main/java/com/example/vitiligo/data` | [目录说明](../app/src/main/java/com/example/vitiligo/data/README.md) |
| `app/src/main/java/com/example/vitiligo/data/auth` | [目录说明](../app/src/main/java/com/example/vitiligo/data/auth/README.md) |
| `app/src/main/java/com/example/vitiligo/data/local` | [目录说明](../app/src/main/java/com/example/vitiligo/data/local/README.md) |
| `app/src/main/java/com/example/vitiligo/data/remote` | [目录说明](../app/src/main/java/com/example/vitiligo/data/remote/README.md) |
| `app/src/main/java/com/example/vitiligo/data/repository` | [目录说明](../app/src/main/java/com/example/vitiligo/data/repository/README.md) |
| `app/src/main/java/com/example/vitiligo/data/sync` | [目录说明](../app/src/main/java/com/example/vitiligo/data/sync/README.md) |
| `app/src/main/java/com/example/vitiligo/domain` | [目录说明](../app/src/main/java/com/example/vitiligo/domain/README.md) |
| `app/src/main/java/com/example/vitiligo/domain/analysis` | [目录说明](../app/src/main/java/com/example/vitiligo/domain/analysis/README.md) |
| `app/src/main/java/com/example/vitiligo/domain/auth` | [目录说明](../app/src/main/java/com/example/vitiligo/domain/auth/README.md) |
| `app/src/main/java/com/example/vitiligo/domain/model` | [目录说明](../app/src/main/java/com/example/vitiligo/domain/model/README.md) |
| `app/src/main/java/com/example/vitiligo/domain/repository` | [目录说明](../app/src/main/java/com/example/vitiligo/domain/repository/README.md) |
| `app/src/main/java/com/example/vitiligo/presentation` | [目录说明](../app/src/main/java/com/example/vitiligo/presentation/README.md) |
| `app/src/main/java/com/example/vitiligo/presentation/auth` | [目录说明](../app/src/main/java/com/example/vitiligo/presentation/auth/README.md) |
| `app/src/main/java/com/example/vitiligo/presentation/components` | [目录说明](../app/src/main/java/com/example/vitiligo/presentation/components/README.md) |
| `app/src/main/java/com/example/vitiligo/presentation/theme` | [目录说明](../app/src/main/java/com/example/vitiligo/presentation/theme/README.md) |
| `app/src/main/res` | [目录说明](../app/src/main/res/README.md) |
| `app/src/main/res/drawable` | [目录说明](../app/src/main/res/drawable/.README.md) |
| `app/src/main/res/values` | [目录说明](../app/src/main/res/values/.README.md) |
| `app/src/test` | [目录说明](../app/src/test/README.md) |
| `app/src/test/java` | [目录说明](../app/src/test/java/README.md) |
| `app/src/test/java/com` | [目录说明](../app/src/test/java/com/README.md) |
| `app/src/test/java/com/example` | [目录说明](../app/src/test/java/com/example/README.md) |
| `app/src/test/java/com/example/vitiligo` | [目录说明](../app/src/test/java/com/example/vitiligo/README.md) |
| `app/src/test/java/com/example/vitiligo/auth` | [目录说明](../app/src/test/java/com/example/vitiligo/auth/README.md) |
| `app/src/test/java/com/example/vitiligo/camera` | [目录说明](../app/src/test/java/com/example/vitiligo/camera/README.md) |
| `app/src/test/java/com/example/vitiligo/data` | [目录说明](../app/src/test/java/com/example/vitiligo/data/README.md) |
| `app/src/test/java/com/example/vitiligo/data/local` | [目录说明](../app/src/test/java/com/example/vitiligo/data/local/README.md) |
| `app/src/test/java/com/example/vitiligo/domain` | [目录说明](../app/src/test/java/com/example/vitiligo/domain/README.md) |
| `app/src/test/java/com/example/vitiligo/presentation` | [目录说明](../app/src/test/java/com/example/vitiligo/presentation/README.md) |
| `app/src/test/java/com/example/vitiligo/remote` | [目录说明](../app/src/test/java/com/example/vitiligo/remote/README.md) |
| `app/src/test/java/com/example/vitiligo/sync` | [目录说明](../app/src/test/java/com/example/vitiligo/sync/README.md) |

## 验证与清理记录

整理日期：2026-11-06。

- 48 个源码目录具有中文说明；100 个 Kotlin 源文件内的 760 个函数声明均已检查中文用途注释，覆盖主程序、JVM 测试和设备测试。另有 3 个 Gradle Kotlin 配置文件纳入无行为变化检查。
- 实际修改 88 个 Kotlin 文件，其余文件已有合适注释。逐文件词法比较确认：移除注释及字符串外空白后，与整理前的 103 个源/构建配置文件完全一致；字符串、签名、表达式和业务逻辑均保留。
- 独立抽查后修正了旧 Lab 转换说明、年月估算年龄说明和测试注释归属问题。
- AAPT2 资源编译通过；`:app:compileDebugKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest --offline` 成功（2分4秒）。单元测试122项，其中121通过、1跳过、0失败；本次不涉及功能变化，没有重复启动模拟器测试。
- `git diff --check` 通过。19 个历史 APK 的 SHA256 均与整理前一致。未提升版本或重新导出 APK，未自动 commit/push。

| 已清理路径 | 内容与范围 |
|---|---|
| `.codex-build/` | 893个历史调试日志、界面截图/XML、临时校验工具和已退出的测试环境文件，约17 MiB |
| `app/build/` | 4100个可重新生成的编译中间文件、测试结果及临时 APK，共526,420,796字节 |
| `build/` | 生成的问题报告1个，128,100字节 |
| `.kotlin/` | 已空的项目临时目录 |

清理合计约519 MiB。上述目录均限定在本项目内、无受Git管理的文件；每个目标删除前检查绝对路径和重解析属性。构建验证结果先汇总后清理，因此原始构建报告目录已移除，后续构建会自动生成。

保留：全部源码/测试/资源、需求/API/设计与历史开发文档、Gradle Wrapper、`local.properties`、`.idea`、`.gradle`依赖与任务缓存，以及`output/`的19个历史安装包。整理期间的快照和检查脚本在结果写入本说明后清理。
