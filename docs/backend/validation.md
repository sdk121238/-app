# 合同校验记录

2026-11-12，App V1.13 接口增量：

- 重新生成全量设计 OpenAPI。75 个操作、59 个路径及 82 个 schema 通过生成器的 JSON、引用、必填属性、路径参数和 operationId 检查。
- 用当前 Server 的运行时合同源复核严格字段校验。标准采集示例在旧 schema 会遇到未声明的 `metadata.clinicCaptureKind`。只合并 V1.13 采集字段后，标准照、参考照、相册照和旧手动标定示例均通过创建和响应结构检查。另核对了 metadata PATCH、非法枚举、错误布尔类型、自动轮廓点数、示例面积和文档链接。
- 本轮验证覆盖文档和 schema。后端运行时、文件上传与游标的联调按 [V1.13 接口合同](v1.13-interface-contract.md) 第 5 节执行。

2026-11-03 完成：

- 75 个 HTTP 操作、59 个路径、81 个 DTO schema；P0 35 项、P1 38 项、P2 2 项。
- JSON 解析、本地引用、operationId 唯一性、路径参数、required 字段存在性通过。
- openapi-spec-validator 0.9.0 的 OpenAPI 3.0.3 标准校验通过。
- 清单75行与 OpenAPI 的方法/路径一一对应。
- 错误响应和采集提交示例符合 schema；嵌套 analysis 色差 PATCH、清空 nullable analysis、审核固定内容版本示例通过。
- CapturePatch 越权 owner 字段及缺少 y 的数组点对象被 schema 拒绝。
- 独立文档审查补充并复核关闭了初始创建授权、上传 URL 续签、授权扩大后的历史回填、审核内容版本与资源版本分离、嵌套 Merge Patch 五项问题。

这证明文档结构及所列示例一致，不代表已有服务器通过业务、权限、并发或真实数据联调。服务端实施仍需执行总说明第10节验收。校验器仅装在忽略的 `.codex-build/openapi-validator` 目录，没有修改全局 Python 环境；本次未构建 APK。
