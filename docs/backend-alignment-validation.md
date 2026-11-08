# V1.7.0 后端接口对齐验证记录

日期：2026-11-05。依据后端API v1.0.0个人工作区35项P0交接。

## 自动验证

| 检查 | 结果 | 证据 |
|---|---|---|
| 最终手机版构建 | 成功，arm64-v8a，版本1.7.0/code10 | `.codex-build/backend-final-arm64.log` |
| 完整JVM | 92项，91通过、1跳过，0失败/错误 | `app/build/test-results/testDebugUnitTest/` |
| Android新增设备测试 | 15项通过 | `.codex-build/backend-final-device.log` |
| 原有历史/图库回归 | 5项通过 | `.codex-build/backend-existing-device-final.log` |
| lintDebug | 0错误、21警告 | `app/build/reports/lint-results-debug.txt` |
| AndroidTest最终编译 | 成功 | 最终手机版构建日志 |
| APK权限/平台/架构 | INTERNET、CAMERA；min26/target35；仅arm64-v8a | aapt2 dump badging |
| APK签名 | 验证通过，与旧包相同证书 | apksigner verify --print-certs |
| 历史安装包 | 16个旧归档全部存在且SHA256不变 | `.codex-build/apk-baseline-before-1.7.json` 对比 |
| 变更格式 | git diff --check通过 | 换行转换提示不属于格式错误 |

桌面JDK HttpURLConnection不支持PATCH的用例明确跳过；设备loopback实测Android原生PATCH、Merge Patch媒体类型、显式null、带引号If-Match及204空正文均通过，不能把这项跳过写成未验证Android PATCH。

新增设备测试使用API37专用模拟器、真实Room/Bitmap/Keystore、合成图片和替换网络边界；HTTP设备测试由设备内ServerSocket接收真实请求。覆盖上传原始字节与SHA、complete READY先于Capture、分页快照、空页游标、幂等重试、412确认丢失响应、修正4xx换键、页内UPSERT/DELETE、云端图片恢复、草稿备份和新ID恢复、旧数据库迁移及加密存储隔离。

独立审查修正前，设备回归确实复现3项故障；对应日志 `.codex-build/backend-review-device-red.log` 保留。旧历史测试曾受模拟器System UI无响应弹窗阻挡，清除弹窗后发现一次旧测试点击了包含“患者”的不可点击文本；测试改为优先精确可点击节点、使用原有15秒期限等待。最终4个历史场景和图库8方向组合测试通过，不把环境弹窗视作App已修复bug。

## 安装包

`D:/ProgramData/android_projects/V1/output/vitiligo-v1.7.0-phone-arm64-debug-20261105-161347-209-1.apk`

- 大小：47,589,788字节（约45.4MiB）。
- SHA256：`B068A4A87E3ADB743945B2CF87CEDFF768F448D2B68737955FA2B0EF437E946A`。
- 签名证书SHA256：`ac38e47e91966bf0861d9822f8598d1cf4a394db590e236427c7b4e382477505`。
- 未提交、未推送；旧APK保留。

## 尚需双方实际联调

电脑后端 `/api/v1/system/health` 已返回 `UP`。没有读取后端真实密码或使用既有患者病例；专用账号的真实登录→创建→图片上传→另端拉取仍应按后端T01～T22验收表执行。当前结果不等同于真实后端业务全量验收、用户实机拍照质量或临床算法验证。

用法见 [后端联调说明](backend-app-integration.md)。
