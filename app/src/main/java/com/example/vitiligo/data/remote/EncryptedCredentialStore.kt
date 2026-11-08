package com.example.vitiligo.data.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.google.gson.Gson
import com.example.vitiligo.domain.auth.AccountRole
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 解析解密后的凭据记录，沿用接口的线上角色白名单。 */
internal fun decodeCredentialRecord(json: String): RemoteCredentials =
    Gson().fromJson(json, RemoteCredentials::class.java).also {
        require(it.accessToken.isNotBlank() && it.refreshToken.isNotBlank() && !it.session.offline)
        require(it.session.profile.role in setOf(AccountRole.PATIENT, AccountRole.HOSPITAL_STAFF))
        require(it.session.profile.organizationId == null)
    }

/** 每个规范化服务器独立密文；令牌与资料统一使用 Keystore AES/GCM 加密后原子提交。 */
internal class EncryptedCredentialStore(context: Context, private val baseUrl: String) : RemoteCredentialStore {
    private val prefs = context.applicationContext.getSharedPreferences("remote-credentials-v1", Context.MODE_PRIVATE)
    private val scope = MessageDigest.getInstance("SHA-256").digest(baseUrl.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private val alias = "vitiligo.remote.$scope"
    private val gson = Gson()
    /** 读取此服务器的密钥，仅在允许创建时生成新的加密密钥。 */
    private fun key(create: Boolean): SecretKey {
        val keystore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keystore.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "加密凭据不可用" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }
    /** 解密并校验凭据；密钥失效或记录损坏时清除本地密文。 */
    @Synchronized override fun load(): RemoteCredentials? {
        val stored = prefs.getString(scope, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            require(bytes.size > 28)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(baseUrl.toByteArray(Charsets.UTF_8))
            val clear = cipher.doFinal(bytes.copyOfRange(12, bytes.size))
            try {
                decodeCredentialRecord(clear.toString(Charsets.UTF_8))
            } finally { clear.fill(0) }
        } catch (_: Exception) {
            // 密钥失效或损坏时不能把密文或平台异常暴露给界面。
            if (!prefs.edit().remove(scope).commit()) throw IOException("失效凭据清理失败")
            null
        }
    }
    /** 以服务器地址绑定的密钥加密并提交凭据，空值表示清除。 */
    @Synchronized override fun save(credentials: RemoteCredentials?) {
        if (credentials == null) {
            if (!prefs.edit().remove(scope).commit()) throw IOException("登录凭据清理失败")
            return
        }
        val encoded = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(true)); cipher.updateAAD(baseUrl.toByteArray(Charsets.UTF_8))
            val clear = gson.toJson(credentials).toByteArray(Charsets.UTF_8)
            try { Base64.encodeToString(cipher.iv + cipher.doFinal(clear), Base64.NO_WRAP) } finally { clear.fill(0) }
        } catch (_: Exception) { throw IOException("登录凭据加密失败") }
        if (!prefs.edit().putString(scope, encoded).commit()) throw IOException("登录凭据保存失败")
    }
}
