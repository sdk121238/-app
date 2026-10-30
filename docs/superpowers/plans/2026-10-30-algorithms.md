# 算法模块升级实施计划

Spec: ../specs/2026-10-30-algorithms-design.md

- [x] 创建 algorithms 注册容器，分割/配准/静态标定/质量/测量/实时逐帧工厂均可替换。
- [x] 复核页接入建议、种子选择、顶点修正、撤销及人工确认；算法在后台线程运行。
- [x] 轮廓和算法版本持久化，数据库 2→3 迁移兼容旧记录，补充解析和映射测试。
- [x] 历史 ORB/RANSAC 真实配准、质量拒绝和可调透明叠加。
- [x] assembleDebug、:app:testDebugUnitTest、:app:lintDebug 成功；交付 output/vitiligo-v1.2-algorithms.apk 和 docs/algorithms-guide.md。

分工：主执行负责模块与分割/编辑界面；独立任务分别负责历史配准及持久化，文件写入范围互不重叠。
沿用用户授权在当前项目开发，不清理未跟踪的 SDK，不操作后端。无目标训练模型时使用明确标注的工程算法建议，不宣称自动诊断。

验证结果：26 项 JVM 测试通过，lint 0 错误、14 警告，最终构建日志 .codex-build/algorithms-release-check.log。额外以 SQLite 执行实际迁移 SQL，确认旧行和路径保留、新列为 null。数据库迁移代理测试验证实际生产 Migration 只执行追加列语句；未执行 Android 设备上的 Room 升级测试。

独立审查及复核完成：拒绝内部孔洞，等待标记检测完成才允许分割，撤销同步恢复算法来源，不覆盖替换模块返回的算法版本。使用本地 OpenCV 5 源码核对 Geometry API，无额外原生依赖。

限制：未运行真实手机、Gemini 相机或原生 OpenCV 端到端测试，无病例准确率数据。单一简单多边形，不支持孔洞/多病灶合并。历史配准按需计算，不保存变换矩阵或改写原图与历史测量。
