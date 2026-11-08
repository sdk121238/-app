/**
 * Android 进程级入口和轻量依赖容器。
 * Room 与 Repository 采用 lazy 创建，只有首次访问时才打开数据库；OpenCV 在启动阶段初始化一次，
 * 初始化状态供标定贴打印和相机页面判断是否能调用视觉算法。
 */
package com.example.vitiligo

import android.app.Application
import org.opencv.android.OpenCVLoader
import com.example.vitiligo.data.sync.*
import com.example.vitiligo.data.remote.*

class VitiligoApplication : Application() {
    var openCvReady: Boolean = false
        private set

    /** 启动时初始化 OpenCV，并记录视觉功能是否可用。 */
    override fun onCreate() {
        super.onCreate()
        // 原生 OpenCV 初始化失败时保留应用可用性，由使用视觉算法的功能显示明确错误。
        openCvReady = runCatching { OpenCVLoader.initLocal() }.getOrDefault(false)
    }

    val backendSettings by lazy { BackendSettings(this) }
    val auth by lazy { ConnectedAuthRepository(this,
        com.example.vitiligo.data.auth.OfflineAuthRepository(com.example.vitiligo.data.auth.PreferencesOfflineSessionStore(this)), backendSettings) }
    private val workspaces = mutableMapOf<String, PatientWorkspace>()
    /** 每次登录创建会话绑定容器，同账号复用数据库；退出前启动的工作不能跨会话写入。 */
    val workspace: PatientWorkspace get() = synchronized(workspaces) {
        val session = auth.session.value
        val offline = session == null || session.offline
        val id = if (offline) "offline" else SyncRules.workspace(backendSettings.baseUrl, requireNotNull(session).profile.id)
        val cacheKey = if (offline) "offline" else requireNotNull(session).sessionId
        workspaces.getOrPut(cacheKey) {
            val expected = session?.sessionId
            val guard = { check(auth.session.value?.sessionId == expected && auth.session.value?.offline == false) { "账号已切换，请重新进入当前页面" } }
            PatientWorkspace(this, id, if (offline) null else auth.boundToSession(requireNotNull(expected)), guard)
        }
    }
    val database get() = workspace.database
    val patients get() = workspace.patients
    val lesions get() = workspace.lesions
    val captures get() = workspace.captures
    val uploads get() = workspace.uploads
    val drafts get() = workspace.drafts
    val capturesDirectory get() = workspace.directory
    /** 替换具体算法只需修改装配，不让各页面直接创建算法实例。 */
    val algorithms by lazy { com.example.vitiligo.algorithms.AlgorithmModules() }
    val patientDeletion get() = workspace.patientDeletion
}
