# auth：登录与账号页面

`AuthScreens.kt` 包括 AuthViewModel、LoginScreen 和 AccountScreen。ViewModel 管理跨旋转的提交状态和错误，防止重复点击；登录页可选择身份或直接离线使用，密码不写入可恢复状态。账号页提供退出确认。根页面按会话 ID 重建导航，退出不复用旧栈。
