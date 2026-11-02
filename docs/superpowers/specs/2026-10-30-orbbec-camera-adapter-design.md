> 历史设计记录：此功能已在 V1.3 移除，不再作为当前构建或使用说明。

# Orbbec 相机适配设计

## 目标

在现有离线随访 App 中增加 Orbbec Gemini 215 外接相机采集能力，同时保留手机 CameraX 作为默认相机。两种设备共用同一患者、病灶、质量分析、图像保存和 Room 数据流程，后续厂商 SDK 可通过统一采集接口扩展。

## 已知约束

- 当前拍摄界面将 CameraX Preview、ImageCapture、ImageAnalysis 直接绑定在一起。
- Orbbec 官方 Android Wrapper v2.0.6 提供 `obsensor_jni`，支持列表包含 Gemini 215，最低固件 1.0.9；其 Android 示例使用 USB 相机、Pipeline 彩色帧和 MJPEG 转换。
- Orbbec 库含约 12 MB arm64 原生核心库，并带扩展资源；应用仅打包 `arm64-v8a` SDK 组件，手机摄像仍使用 CameraX。
- 只集成 `obsensor_jni` 库，不引入 Wrapper 示例 App、签名配置或密钥。
- 相机 SDK 无硬件时，现有手机采集功能必须不变；未连接设备或授权失败要提供明确状态与返回方式。

## 方案比较

1. 在 CameraX 页面内直接加入 Orbbec 条件分支：改动短，但设备 API 会渗入 UI 与质量分析，未来每新增厂商都要复制流程。
2. 抽象统一帧采集接口，CameraX 作为默认适配器，Orbbec 作为可选适配器（采用）：额外建立帧格式/生命周期适配层，但质量分析、保存、离线记录共享，利于后续插拔其他 SDK。
3. 先做独立 Orbbec 示例页面：可快速验证 SDK，但无法在项目主工作流完成患者记录和分析，不满足持续功能开发目标。

## 设计

- 定义相机设备来源、通用连接状态、彩色帧和适配器生命周期接口。
- CameraX 继续使用原有预览、实时质量门控与高分辨率 JPEG 路径。
- Orbbec 适配器以 SDK USB 设备事件管理上下文和 Pipeline，优先协商彩色 MJPEG/RGB 流；消费回调时复制像素并及时关闭帧句柄。使用应用生命周期取消/释放 Pipeline、Device、OBContext。
- 相机 UI 可选择手机或 Orbbec；Orbbec 未授权/未连接/未支持时解释状态，不静默切换。SDK 帧在 Compose 中预览；拍摄时把 RGB 转为 JPEG 后交给既有拍后标定、质量检查、病灶勾画和本地工作流。
- Orbbec 目前沿用拍后检测和分析；CameraX 专属实时 ArUco/质量门控不应用于 Orbbec 预览，后续另行抽象为跨来源实时分析能力。
- 现有 `deviceModel` 字段保存相机型号和固件版本，暂不迁移数据库增加分辨率/帧格式字段。
- 应用 ABI 先限制为 arm64-v8a，减少无效 32 位原生库；debug/release 不使用上游示例签名。

## 验收

- 项目可编译；SDK 缺席时 CameraX 主流程仍可构建和运行。
- Orbbec 来源能明确呈现未连接/连接中/已就绪/错误状态，断开后释放资源。
- 已连接并获 USB 授权时能显示彩色流、采集原图 JPEG，并进入原有分析/本地保存路径。
- 原图不被算法覆盖；预览不会持有 SDK 帧句柄，长时间预览不会累积帧资源。
- 不声称未经 Gemini 215 真机验证的实际工作状态；硬件验证项明确记录。
