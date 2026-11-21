# 共享图像算法与维护

两版通过 VitiligoApplication.algorithms 装配 AlgorithmModules。接口与版本信息见 [算法目录](../app/src/main/java/com/example/vitiligo/algorithms/README.md)。

## 小贴与颜色

标准贴片为 54 × 28 mm，字典 DICT_4X4_50，ID 0，标记边长 20 mm，左上角位于贴片的 (2,4) mm。三块中性色参考各 8 × 20 mm，左上角位于 (24,4)、(34,4)、(44,4) mm，对应打印目标 RGB 16、128、240。实际打印必须使用 100% 大小并用尺核对码边长。

ArUcoCalibration.kt 检查唯一标记、角点和完整参考块，透视展开后拟合逐 RGB 通道线性修正。打印色块的反射特性尚需实物验证；当前校正为工程近似。

## 拍摄与计量

LiveCaptureAnalyzer.kt 分析 CameraX 帧的裁切、旋转、行跨度、标记几何、曝光、清晰度与稳定性，坐标由 CameraX 变换映射到预览。两版共享门控核心，斑斓另由 BanlanCameraLock.kt 确认曝光、白平衡、对焦锁定。工程阈值集中在 LiveCaptureThresholds 与 BanlanCaptureSettings。

PolygonMeasurement.kt 计算轮廓像素面积，按像素/毫米比例平方换算为 mm²，存储保留原单位，消费界面换算成 cm² 并标注平面估算。综合色差采用校正后的 Lab 欧氏距离，与同图参考皮肤比较。

斑斓的相册导入、未通过实时门控或参数锁定的照片只能记录外观。定量趋势仅采用同小斑点、同算法和标定版本的有效测量。

## 轮廓与图像对齐

医生版可生成传统分割建议并人工修正；斑斓复核以框选为入口。ContourGeometry 拒绝自交和退化轮廓，完整贴片区域会被排除。单多边形不表达内部孔洞。

ImageRegistration.kt 实现 ORB 特征匹配和 RANSAC 平面变换，并检查内点数、覆盖范围、重投影及几何结果。HistoricalAlignmentPanel 共用该实现，以两版各自文案显示结果。对齐用于回看构图，不修改原图和既有面积。

## 替换和验证

新算法实现已有接口，通过 AlgorithmModules 装配；保持原图坐标、明确版本、失败结果和协程取消语义。验证包含 JVM 几何/序列化规则、设备 OpenCV 与 CameraX 测试，以及实体手机重复拍摄。相机门控与颜色重复性仍需两款目标手机实物验收。
