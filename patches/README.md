# Orbbec SDK 版本与兼容补丁

主仓库统一使用 `master` 分支。Orbbec SDK 兼容版本保存在同一远端仓库的固定标签 `orbbec-sdk-v2.0.6-project` 下，子模块仍由主仓库记录的提交号固定，不依赖额外开发分支。

当前主仓库固定的 SDK 提交为 `9fccdc5041f1f76c876d20b78d7f18f2cc4a8a14`，已包含项目必需的三处兼容修改。上游来源为 Orbbec 官方 Android Wrapper v2.0.6，对应上游提交 `b7252b7ae2d648d30f8d77c6caf7f14f6b1df816`；原始镜像地址为 https://gitee.com/orbbecdeveloper/OrbbecSDK-Android-Wrapper.git 。

## 首次克隆或初始化

```powershell
git clone --recurse-submodules https://github.com/sdk121238/-.git
```

已有主仓库时，在项目根目录执行：

```powershell
git submodule sync --recursive
git submodule update --init --recursive
```

Git 使用主仓库记录的确切提交，固定标签保证 SDK 提交在远端可获取。固定提交已包含兼容修改，随后配置本机 SDK 路径并同步 Gradle 即可。请使用上方固定版本的初始化命令，不使用 `git submodule update --remote` 跟随主仓库分支。

## 补丁用途

`orbbec-android-wrapper-v2.0.6.patch` 仍保留，用于核对当前兼容修改或从原始上游版本重建。这些修改涉及 ABI/CMake 构建配置、CMake 最低版本及 Android USB 广播/授权兼容。

当前兼容版本可执行以下只读检查，确认补丁已经生效；不要重复应用：

```powershell
git -C .orbbec-android-v2 apply --reverse --check ../patches/orbbec-android-wrapper-v2.0.6.patch
```

只有从原始上游提交重建兼容版本时，才执行正向检查与应用：

```powershell
git -C .orbbec-android-v2 apply --check ../patches/orbbec-android-wrapper-v2.0.6.patch
git -C .orbbec-android-v2 apply ../patches/orbbec-android-wrapper-v2.0.6.patch
```

今后修改 SDK 时，应将新 SDK 提交保存在自己的新版本标签下，再更新 `master` 的子模块指针、标签说明和必要补丁。已经发布的版本标签保持不变，不覆盖旧标签。不要把项目兼容提交推向无写权限的官方上游仓库。
