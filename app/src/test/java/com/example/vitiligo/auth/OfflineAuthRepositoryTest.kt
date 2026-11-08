package com.example.vitiligo.auth

import com.example.vitiligo.domain.auth.*
import com.example.vitiligo.data.auth.OfflineAuthRepository
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test

/** 使用真实 Repository 与内存持久层验证登录生命周期，不依赖 Android 或网络。 */
class OfflineAuthRepositoryTest {
    private class Store : OfflineSessionStore {
        var saved: AuthSession? = null
        var fail = false
        /** 读取内存会话，隔离磁盘依赖。 */
        override fun load() = saved
        /** 保存会话并支持模拟写盘失败，验证状态发布时机。 */
        override suspend fun save(session: AuthSession?) { if (fail) error("磁盘失败"); saved = session }
    }
    /** 验证离线登录允许空密码，且只保存未经服务端验证的身份。 */
    @Test fun loginAcceptsEmptyPasswordAndPersistsOnlyUnverifiedProfile() = runTest {
        val store = Store(); val repo = OfflineAuthRepository(store)
        repo.login(LoginRequest("  doctor01  ", "secret", AccountRole.HOSPITAL_STAFF))
        val session = requireNotNull(repo.session.value)
        assertTrue(session.offline)
        assertEquals("doctor01", session.profile.account)
        assertEquals(AccountRole.HOSPITAL_STAFF, session.profile.role)
        assertTrue(session.profile.permissions.isEmpty())
        assertFalse(session.toString().contains("secret"))
        assertEquals(session, OfflineAuthRepository(store).session.value)
        repo.login(LoginRequest("patient", ""))
        assertEquals(AccountRole.PATIENT, repo.session.value?.profile?.role)
    }
    /** 验证访客切换、刷新和退出均不访问网络或删除业务数据。 */
    @Test fun guestRefreshAndLogoutHaveNoNetworkOrDataDeletion() = runTest {
        val store = Store(); val repo = OfflineAuthRepository(store)
        repo.continueOffline(); val guest = repo.session.value
        assertEquals(AccountRole.GUEST, guest?.profile?.role)
        repo.refreshSession(); assertEquals(guest, repo.session.value)
        repo.logout(); assertNull(repo.session.value); assertNull(OfflineAuthRepository(store).session.value)
    }
    /** 验证持久化失败时不会向调用方报告登录或退出成功。 */
    @Test fun failedPersistenceDoesNotClaimLoginOrLogoutSuccess() = runTest {
        val store = Store(); val repo = OfflineAuthRepository(store)
        store.fail = true
        try { repo.continueOffline(); fail() } catch (_: IllegalStateException) { }
        assertNull(repo.session.value)
        store.fail = false; repo.continueOffline(); val before = repo.session.value
        store.fail = true
        try { repo.logout(); fail() } catch (_: IllegalStateException) { }
        assertEquals(before, repo.session.value)
    }
    /** 验证在线会话缓存不能被误恢复成离线身份。 */
    @Test fun onlineStoredSessionIsNotRestoredAsOfflineIdentity() {
        val store = Store()
        store.saved = AuthSession("id", AccountProfile("id", "a", "A", AccountRole.PATIENT), false, 1)
        assertNull(OfflineAuthRepository(store).session.value)
    }
    /** 验证请求与响应的调试输出不会泄露密码或令牌。 */
    @Test fun requestAndServerResponseDoNotPrintSecrets() {
        assertFalse(LoginRequest("a", "secret").toString().contains("secret"))
        val profile = AccountProfile("id", "a", "A", AccountRole.PATIENT)
        assertFalse(AuthenticationResponse(profile, "access-secret", "refresh-secret", 1).toString().contains("secret"))
    }
    /** 验证退出在写盘后被取消时仍能发布已退出状态。 */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun cancellingLogoutAfterDiskWriteStillPublishesLoggedOutState() = runTest {
        val started = CompletableDeferred<Unit>(); val finish = CompletableDeferred<Unit>()
        val store = object : OfflineSessionStore {
            var saved: AuthSession? = null
            /** 读取用于取消场景的内存会话。 */
            override fun load() = saved
            /** 写入退出状态后触发取消，模拟磁盘成功而协程中断的边界。 */
            override suspend fun save(session: AuthSession?) {
                saved = session
                if(session == null) { started.complete(Unit); finish.await() }
            }
        }
        val repo = OfflineAuthRepository(store); repo.continueOffline()
        val operation = launch { repo.logout() }
        runCurrent(); started.await()
        operation.cancel(); finish.complete(Unit); operation.join()
        assertNull(store.saved)
        assertNull(repo.session.value)
    }
}
