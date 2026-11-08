package com.example.vitiligo.sync

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.data.remote.EncryptedCredentialStore
import com.example.vitiligo.data.remote.RemoteCredentials
import com.example.vitiligo.domain.auth.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 真实 Android Keystore/GCM 往返；测试凭据仅为固定假字符串，不访问任何服务器。 */
@RunWith(AndroidJUnit4::class)
class CredentialEncryptionDeviceTest {
    /** 验证令牌对经真实密钥加密后可整体恢复，不同服务地址无法读取。 */
    @Test fun encryptedTokensRestoreTogetherAndDifferentServerCannotReadThem() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val address = "https://${UUID.randomUUID()}.invalid/api/v1"
        val store = EncryptedCredentialStore(context, address)
        val other = EncryptedCredentialStore(context, "$address-other")
        val session = AuthSession("fixture-session", AccountProfile("fixture-user", "fixture", "测试", AccountRole.PATIENT), false, 123)
        try {
            store.save(RemoteCredentials("fake-access-secret", "fake-refresh-secret", 9999, session))
            val restored = store.load()!!
            assertEquals("fake-access-secret", restored.accessToken)
            assertEquals("fake-refresh-secret", restored.refreshToken)
            assertEquals(session, restored.session)
            assertNull(other.load())
            val disk = context.getSharedPreferences("remote-credentials-v1", Context.MODE_PRIVATE).all.values.joinToString()
            assertFalse(disk.contains("fake-access-secret")); assertFalse(disk.contains("fake-refresh-secret"))
            store.save(null)
            assertNull(store.load())
        } finally { store.save(null) }
    }
}
