# Orbbec SDK 兼容补丁

主仓库通过 `.gitmodules` 记录已有的 Orbbec 官方开发者镜像，子模块提交固定在 `b7252b7ae2d648d30f8d77c6caf7f14f6b1df816`。不追踪远端最新分支，避免 SDK 自动升级改变构建结果。若通过 GitHub 获取同一官方仓库，应仍使用主仓库记录的提交。

`orbbec-android-wrapper-v2.0.6.patch` 保存当前 SDK 的三个本地兼容性修改：构建 ABI/CMake 配置、CMake 最低版本、Android USB 动态广播和授权兼容。补丁由现有工作区差异导出，不包含编译产物或签名密钥。

## 首次克隆后

在项目根目录初始化固定版本的子模块：

```powershell
git submodule update --init --recursive
```

确认补丁可应用，再应用：

```powershell
git -C .orbbec-android-v2 apply --check ../patches/orbbec-android-wrapper-v2.0.6.patch
git -C .orbbec-android-v2 apply ../patches/orbbec-android-wrapper-v2.0.6.patch
```

然后配置本机 Android SDK 路径并进行 Gradle 同步、构建。

## 已有本地 SDK 时

当前工作区已经具备这些修改，无需重复应用。可以用反向检查确认补丁已在工作区中生效；此命令只检查，不回退文件：

```powershell
git -C .orbbec-android-v2 apply --reverse --check ../patches/orbbec-android-wrapper-v2.0.6.patch
```

应用补丁后，Git 将显示子模块存在本地修改，这是预期状态。主仓库的子模块指针记录上游提交，补丁记录本地兼容性差异；提交时应同时包含 `.gitmodules`、补丁和本说明。

后续若更改 SDK，需更新补丁并验证。不要直接用更新或重置子模块的操作覆盖尚未保存的本地修改。
