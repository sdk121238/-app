package com.example.vitiligo.data.remote

import android.content.Context
import com.example.vitiligo.BuildConfig
import java.io.IOException

/** 服务器地址只可在退出状态保存；发布版本拒绝明文 HTTP。 */
class BackendSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("backend-settings-v1", Context.MODE_PRIVATE)
    internal val lock = Any()
    private val guards = mutableListOf<() -> Boolean>()
    private var operations = 0
    var baseUrl: String
        get() = synchronized(lock) { preferences.getString("baseUrl", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL }
        set(value) = synchronized(lock) {
            val normalized = BackendAddress.normalize(value, BuildConfig.DEBUG)
            check(operations == 0 && guards.none { it() }) { "请先退出账号，再保存服务器地址" }
            if (!preferences.edit().putString("baseUrl", normalized).commit()) throw IOException("服务器地址保存失败")
        }
    /** 登记会话检查，存在活动身份时阻止切换服务器。 */
    internal fun registerGuard(guard: () -> Boolean) = synchronized(lock) { guards.add(guard); Unit }
    /** 锁定一次操作所用的规范服务器地址并登记活动操作。 */
    internal fun begin(): String = synchronized(lock) {
        // 发布版首次启动仍允许使用离线入口；明文地址无法保存，也无法发送请求。
        val normalized = BackendAddress.normalize(baseUrl, allowHttp = true)
        operations++
        normalized
    }
    /** 释放活动操作计数，使空闲时可以修改服务器地址。 */
    internal fun end() = synchronized(lock) { operations--; Unit }
    companion object { const val DEFAULT_BASE_URL = "http://127.0.0.1:8080/api/v1" }
}
