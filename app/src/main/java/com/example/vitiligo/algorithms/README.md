# 可替换图像算法

`AlgorithmModules.kt` 在 Application 中集中装配算法；界面通过接口调用，不自行创建基础实现。

- `LesionSegmentation.kt`：分割接口、原图坐标输入输出、传统亮度/颜色连通区域建议。自动模式找封闭浅色候选，种子模式按颜色容差寻找指定区域；触及边界、过大或过小的区域拒绝返回。
  提取边界时检查层级，单多边形契约无法表达内部孔洞时拒绝候选，禁止静默填洞。
- `StickerExclusion.kt`：根据 ID 0 标记角点和标准贴片物理尺寸，透视映射整个贴片的排除区域。
- `ContourGeometry.kt`：多边形退化、重复点和自交检查。
- `PolygonMeasurement.kt`：统一原图轮廓面积、颜色校正与正常皮肤色差计算。
- `ImageRegistration.kt`：历史 ORB 特征、匹配筛选、RANSAC 平面配准和质量拒绝。

替换方式：在 `VitiligoApplication.algorithms` 装配新的 `AlgorithmModules(segmentation = 自定义实现, registration = 自定义实现)`；实现保留原图像素坐标、明确版本、失败原因和协程取消语义。训练模型可实现同一契约，但应先用目标相机图像验证。

算法建议没有临床准确率承诺。自动轮廓必须人工检查；历史平面配准不会修改原照片或既有面积数值，且不解决皮肤三维形变。实时 CameraX 门控仍使用专用逐帧分析器，可通过同一容器的 `live` 工厂替换，默认行为保持不变。

## 目录维护说明（2026-11-06）

可替换图像算法：分割、轮廓测量、配准和标定贴排除；保持原图坐标、版本和失败语义。

当前源码/资源：`AlgorithmModules.kt`、`ContourGeometry.kt`、`ImageRegistration.kt`、`LesionSegmentation.kt`、`PolygonMeasurement.kt`、`StickerExclusion.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
