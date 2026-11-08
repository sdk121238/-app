# 白癜风数字化采集平台 V1

开发阅读入口：[源码目录、函数注释与清理说明](docs/source-comments-and-cleanup.md)。各源码目录附有中文说明，函数声明旁说明用途。

当前 V1.8.0 对齐后端 API1.1.0：增加患者电话、性别、出生年月、主治医生及医生在线只读查阅，患者卡片更紧凑，病灶部位支持预设与自定义。操作与范围见 [V1.8说明](docs/patient-api11-guide.md)。V1.7.1 已增加密码显示切换和分组“我的”页面；V1.7.0 已接入真实登录、个人病例/图片同步及独立离线工作区。手机接电脑的步骤见 [后端联调说明](docs/backend-app-integration.md)。旧离线病例不会自动上传或归属云端账号。

后端规划资料：[完整接口与数据存储设计](docs/backend/README.md) · [逐项接口清单](docs/backend/api-catalog.md) · [OpenAPI 定义](docs/backend/backend-v1.openapi.json)。规划共75项，实际接入以2026-11-05后端交接的35项P0为准。

V1.6.0 增加离线登录、患者/医院身份展示、“我的”账号及退出功能，并预留后端认证接口。当前密码不验证，角色不构成授权，各身份共用本机数据。详见 [认证接口对接文档](docs/auth-api-contract.md)。

原生 Android Kotlin 的离线优先 V1：手机 + 标定贴 + App。

当前包含患者/病灶管理、CameraX 拍照、应用私有目录保存、标定贴基础校验、2D 面积与 Lab 颜色分析、历史趋势、本地草稿及手动云端同步。离线入口不依赖网络；未实现 Wood 光源、3D 或多光谱。

V1.1 使用统一的紫色原生 Compose 界面，提供患者搜索/删除、手机相机拍照、照片复核和历史趋势。使用入口与改版说明见 [界面使用说明](docs/ui-refresh-guide.md)。

V1.2 增加传统算法轮廓建议、种子引导分割、人工顶点修正与确认、轮廓留档，以及历史 ORB/RANSAC 平面叠加。算法通过集中容器按接口替换，详见 [算法功能使用说明](docs/algorithms-guide.md)。

V1.3 已移除外接相机 SDK，仅使用手机 CameraX。每次 APK 构建会在 `output/` 导出带版本、构建类型、架构和毫秒时间戳的独立安装包，保留旧包，详见 [V1.3 说明](docs/release-1.3-phone-only.md)。

## 打开与构建

V1.4 优化离线随访：持久草稿、三步复核、首页快捷复拍、上次照片构图参考，以及历史任意两次比较。详见 [随访流程说明](docs/followup-flow-guide.md)。

V1.5 增加相册图片导入分析：进入采集页选择“相册”，无需现场拍照或相机授权，复用标定、轮廓修正与分析保存。详见 [相册导入说明](docs/gallery-import-guide.md)。

V1.5.1 修复“查看历史与趋势”在记录异步加载时的闪退，统一列表与排序结果的数据快照。详见 [修复与回归说明](docs/history-crash-fix-1.5.1.md)。

V1.5.2 扩大拍摄预览，合并顶部工具栏和底部按钮，把构图及质控详情移至弹窗。详见 [取景界面说明](docs/camera-preview-guide.md)。

使用 Android Studio 打开项目根目录，等待 Gradle 同步后运行 `app`。需要 Android SDK 35、JDK 17 和网络可用的 Gradle 依赖缓存。


命令行验证：

```text
gradlew.bat test
gradlew.bat assembleDebug
```

真实后端接入时实现 `UploadDataSource`，保留 Room 和离线队列即可。

## 项目目录说明

每个可维护目录都放有一份中文 `README.md`，说明目录目的、子目录和文件职责。可以从以下目录索引开始：

- [`app/`](app/README.md)：Android 应用模块及其源码、资源、测试。
- [`docs/`](docs/README.md)：设计文档、实施计划和数据格式说明。
- [`gradle/`](gradle/README.md)：Gradle Wrapper 文件。
- [`.superpowers/`](.superpowers/README.md)：实施过程记录。
- [完整目录索引](docs/project-directory-guide.md)：汇总各级目录用途、源码职责和项目入口。

`build/`、`.gradle/`、`.kotlin/` 和 `.idea/` 是构建产物、缓存或 IDE 状态目录，内容可能自动生成或被工具覆盖，因此不在其中放置目录说明。
