# 测试包路径 com.example

本目录是测试代码命名空间的中间层。当前项目沿用 `com.example.vitiligo` 的示例包名。

## 子目录

- `vitiligo/`：应用根包对应的测试目录。

正式调整包名时应与生产源码、Gradle namespace 和测试 package 声明一并迁移。

## 目录维护说明（2026-11-06）

应用命名空间的中间层；不要单独移动，重命名时需要同步修改包名与引用。

子目录：[vitiligo/](vitiligo/README.md)。

维护要点：函数旁的中文注释说明用途；修改行为时同步维护注释和相关测试。生成的 build、KSP、Room 实现不属于可手工维护源码。
