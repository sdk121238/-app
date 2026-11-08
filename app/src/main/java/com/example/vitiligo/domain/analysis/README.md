# domain/analysis：基础分析算法

这里实现领域分析接口的 V1 基础版本，包括标定比例换算、质量检查、二维面积、Lab 色差和历史数据对齐判定。

## 文件

- `BasicAnalyzers.kt`：提供 `BasicCalibrationAnalyzer`、`BasicQualityChecker`、`BasicLesionAnalyzer` 和 `BasicHistoryAligner`。

面积结果以像素面积除以比例尺平方得到，属于二维投影面积；色差使用当前实现的基础 Lab 欧氏距离。它们是随访辅助计算，不应包装成诊断结论或宣称临床验证。算法变化时更新版本标识并考虑旧数据可比性。

## 目录维护说明（2026-11-06）

基础可解释计算：标定比例、面积和颜色差等实现；精度与有效性由输入及质控决定。

当前源码/资源：`BasicAnalyzers.kt`。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
