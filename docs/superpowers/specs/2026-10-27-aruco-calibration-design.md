# V1 ArUco 标定贴与图像校正规格

## 意图

将现有拍照后手动点选标尺的流程升级为可复现的原生 Android 自动标定：固定一张可打印目标，自动识别 ArUco ID、计算局部图像尺度并采样中性参考块；识别失败时继续允许手动标定，离线拍摄不能因此被阻断。

## 标定目标规格

- 外形：54 × 28 mm。
- 位置以左上角为原点；ArUco 黑色外框边长 20 mm，左上位置 (2, 4) mm。
- ArUco 字典：`DICT_4X4_50`；预期 ID：0。
- 中性参考块：黑、灰、白，各 8 × 20 mm；左上角依次为 (24, 4)、(34, 4)、(44, 4) mm；编码用 sRGB 目标值分别为 (16,16,16)、(128,128,128)、(240,240,240)。
- 目标用途为工程采集验证。打印机、纸张、油墨和光照会改变实际反射值；未用仪器测定实际批次前，不得把默认 sRGB 值称作临床色彩标准或据此宣称临床级校正。
- 优先使用哑光、低反光材料；皮肤接触胶黏材料的生物相容性未由本软件规格保证。

## 目标与边界

- 识别固定 ID 0 的标记，并给出四角、像素尺度和检测状态。
- 基于已知标记外边长计算照片平面尺度；通过标记四角建立平面单应性，采样三个参考块的内缩区域，避免边缘污染。
- 依据三个灰阶块拟合逐 RGB 通道的线性校正，输出校正后病灶与邻近参考皮肤的 Lab/ΔE；保存校正参数、实测块值和算法版本。
- UI 展示识别/尺度/参考块状态；缺标记、目标 ID 错误、遮挡、裁切、低像素尺寸或参考块失真时，不静默套用校正；提供重拍和手动尺度兜底，并标示结果未校正。
- 目标图样必须由同一 ArUco 字典生成器产生，不能手绘伪造模块；提供实际尺寸打印文件及 100% 打印提示。
- 离线 Room 与待上传队列保持现状；不实现未定义的服务器上传协议。

## 非目标

- 不输出诊断结论；不声称临床验证或达到医疗计量标准。
- 不实现 Wood 光源、3D、多光谱、自动病灶分割或未提供规格的定制色卡矩阵校正。
- 不默认假设打印出的 sRGB 色块具有已知光谱反射率。

## 方案比较与选择

1. 保留人工点选标尺：改动最少，但不满足自动识别和重复定位要求。
2. 使用未经版本锁定的第三方 Android OpenCV-contrib AAR：集成快，但二进制来源/版本可复现性不足。
3. 使用 OpenCV 官方 Android AAR `org.opencv:opencv:5.0.0.1`，通过 OpenCV 5 的 `org.opencv.objdetect.ArucoDetector` / `Dictionary` API 生成和识别标记；Kotlin UI 与 Room 继续沿用现有架构。选择此方案是因为 ArUco 已由 OpenCV 5 的 objdetect Java API 暴露，不需要自编 contrib SDK。代价是 APK 增大、原生初始化和 ABI/16 KB page-size 兼容性必须在实际包上核验。

## 数据与兼容

- 在领域标定信息中保留标记字典/ID、物理边长、像素尺度、三个实测参考块值、校正参数、校正状态及算法版本。
- Room 增加相应列并提供从 schema v1 到 v2 的显式迁移，现有患者/病灶/采集/队列数据不能被 destructive migration 删除。
- 旧记录继续可读；缺少新标定字段的旧数据显示“未记录/未校正”。

## 验收

- 打印目标含正确 `DICT_4X4_50` ID 0 编码，尺寸以 mm 标注；打印按 100% 实际大小。
- 应用可在支持 ABI 的 Android 设备上加载 OpenCV、识别 ID 0 并拒绝其他 ID；尺度、块采样与校正状态写入本地记录。
- 无标记及误标记时可恢复；保留原图、本地记录和手动标定流程。
- 完成 Gradle debug 构建；运行时相机和贴片识别仍需实体设备验证。

## 技术依据

- OpenCV ArUco marker detection: https://docs.opencv.org/4.12.0/d5/dae/tutorial_aruco_detection.html
- OpenCV Android Maven AAR setup: https://docs.opencv.org/5.0/tutorials/introduction/android_binary_package/dev_with_OCV_on_Android.html
- OpenCV 5 Java ArUco API: https://docs.opencv.org/5.0/javadoc/org/opencv/objdetect/ArucoDetector.html
- OpenCV 5 ArUco marker generation API: https://docs.opencv.org/5.0/javadoc/org/opencv/objdetect/Objdetect.html
