package com.example.vitiligo.data.auth

import android.content.Context
import com.example.vitiligo.domain.auth.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 仅保存离线会话摘要；不允许借此保存线上身份、密码、令牌或真实授权。 */
class PreferencesOfflineSessionStore(context: Context) : OfflineSessionStore {
    private val preferences = context.getSharedPreferences("offline_identity_v1", Context.MODE_PRIVATE)
    /** 恢复合法的离线会话摘要，损坏记录按无会话处理。 */
    override fun load(): AuthSession? = try {
        val sessionId = preferences.getString("sessionId", null)
        val id = preferences.getString("userId", null)
        val account = preferences.getString("account", null)
        val role = preferences.getString("role", null)?.let(AccountRole::valueOf)
        val createdAt = preferences.getLong("createdAt", 0)
        if (sessionId.isNullOrBlank() || id.isNullOrBlank() || account.isNullOrBlank() || role == null || createdAt <= 0) null
        else AuthSession(sessionId, AccountProfile(id, account, account, role), true, createdAt)
    } catch (_: Exception) { null } // 损坏摘要回到登录，不影响 Room 病例和照片。

    /** 在后台保存或清除离线摘要，提交失败时向调用方报错。 */
    override suspend fun save(session: AuthSession?) = withContext(Dispatchers.IO) {
        require(session == null || session.offline) { "线上会话不得存入离线身份文件" }
        val editor = preferences.edit().clear()
        if (session != null) editor.putString("sessionId", session.sessionId).putString("userId", session.profile.id)
            .putString("account", session.profile.account).putString("role", session.profile.role.name)
            .putLong("createdAt", session.createdAt)
        check(editor.commit()) { "无法保存登录状态，请检查本机存储空间后重试" }
    }
}
