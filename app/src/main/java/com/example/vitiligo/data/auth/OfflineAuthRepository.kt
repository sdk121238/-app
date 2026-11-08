package com.example.vitiligo.data.auth

import com.example.vitiligo.domain.auth.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** 离线身份入口，具体实现由会话回归用例约束；不进行网络验证。 */
class OfflineAuthRepository(private val store: OfflineSessionStore) : AuthRepository {
    override val offlineMode = true
    private val mutable = MutableStateFlow(store.load()?.takeIf { it.offline })
    override val session = mutable.asStateFlow()
    private val mutex = Mutex()
    /** 只验证本机字段是否可用，不验证密码或医院身份，不颁发权限。 */
    override suspend fun login(request: LoginRequest) = mutex.withLock {
        val account = request.account.trim()
        require(account.isNotBlank() && account.length <= 128) { "请输入不超过128字的账号或本机称呼" }
        require(request.requestedRole != AccountRole.GUEST) { "访客请使用直接离线入口" }
        enter(account, request.requestedRole)
    }
    /** 以本机访客身份进入离线工作区。 */
    override suspend fun continueOffline() = mutex.withLock { enter("本机访客", AccountRole.GUEST) }
    /** 生成新的离线会话摘要并持久化后发布。 */
    private suspend fun enter(account: String, role: AccountRole) {
        val session = AuthSession(UUID.randomUUID().toString(),
            AccountProfile("offline-${UUID.randomUUID()}", account, account, role), true, System.currentTimeMillis())
        // 先确保持久化成功再切换导航；磁盘失败不显示虚假的登录成功。
        publish(session)
    }
    /** 本地写盘一旦开始，必须完整发布；页面退出取消不能留下磁盘/内存不同的身份。 */
    private suspend fun publish(session: AuthSession?) = withContext(NonCancellable) {
        store.save(session)
        mutable.value = session
    }
    /** 清除离线摘要并通知会话订阅者。 */
    override suspend fun logout() = mutex.withLock { publish(null) }
    /** 离线身份无需刷新凭据，此入口保持当前会话。 */
    override suspend fun refreshSession() { /* 离线身份没有过期凭证，不发送刷新请求。 */ }
}
