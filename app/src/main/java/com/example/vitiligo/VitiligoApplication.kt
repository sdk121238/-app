/**
 * Android 进程级入口和轻量依赖容器。
 * Room 与 Repository 采用 lazy 创建，只有首次访问时才打开数据库；OpenCV 在启动阶段初始化一次，
 * 初始化状态供标定贴打印和相机页面判断是否能调用视觉算法。
 */
package com.example.vitiligo

import android.app.Application
import android.content.Context
import android.os.Build
import org.opencv.android.OpenCVLoader
import com.example.vitiligo.data.sync.*
import com.example.vitiligo.data.remote.*
import com.example.vitiligo.domain.auth.AccountRole
import com.example.vitiligo.domain.auth.AuthSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class VitiligoApplication : Application() {
    // 只记住进程内已解锁的会话，系统重建进程后重新验证设备凭据。
    private val unlockedSession = MutableStateFlow<String?>(null)
    internal var unlockedDoctorSession: String?
        get() = unlockedSession.value
        set(value) { unlockedSession.value = value }
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var openCvReady: Boolean = false
        private set

    /** 启动时初始化 OpenCV，并记录视觉功能是否可用。 */
    override fun onCreate() {
        super.onCreate()
        // 原生 OpenCV 初始化失败时保留应用可用性，由使用视觉算法的功能显示明确错误。
        openCvReady = runCatching { OpenCVLoader.initLocal() }.getOrDefault(false)
        if (BuildConfig.BANLAN) return
        val scheduler = WorkspaceSyncScheduler(this)
        processScope.launch {
            combine(auth.session, unlockedSession) { session, _ ->
                val online = session?.takeUnless { it.offline }
                online?.sessionId to (online?.let(::canSync) == true)
            }.distinctUntilChanged().collectLatest { (sessionId, eligible) ->
                scheduler.cancelOtherSessions(sessionId)
                if (sessionId == null || !eligible) return@collectLatest
                val workspace = backgroundWorkspace(sessionId) ?: return@collectLatest
                if (scheduler.ensurePeriodic(sessionId)) scheduler.ensureUpload(sessionId)
                workspace.database.sync().observeWaitingUploads().distinctUntilChanged().collect { waiting ->
                    if (waiting.isNotEmpty() && backgroundWorkspace(sessionId) != null) {
                        scheduler.ensureUpload(sessionId)
                    }
                }
            }
        }
    }

    val backendSettings by lazy { BackendSettings(this) }
    val auth by lazy { ConnectedAuthRepository(this,
        com.example.vitiligo.data.auth.OfflineAuthRepository(com.example.vitiligo.data.auth.PreferencesOfflineSessionStore(this)), backendSettings) }
    private val workspaces = mutableMapOf<String, PatientWorkspace>()
    /** 消费版的数据放在独立空间，并且没有远端传输。 */
    internal val banlanWorkspace by lazy { PatientWorkspace(this, "banlan-local", null, {}, actorId = "banlan-local") }
    /** 每次登录创建会话绑定容器，同账号复用数据库；退出前启动的工作不能跨会话写入。 */
    val workspace: PatientWorkspace get() = workspaceFor(auth.session.value)

    internal fun backgroundWorkspace(sessionId: String): PatientWorkspace? {
        val session = auth.session.value?.takeIf { it.sessionId == sessionId && canSync(it) } ?: return null
        return workspaceFor(session)
    }

    private fun canSync(session: AuthSession): Boolean {
        if (session.offline) return false
        if (Build.VERSION.SDK_INT < 30 || session.profile.role != AccountRole.HOSPITAL_STAFF ||
            unlockedDoctorSession == session.sessionId) return true
        val workspaceId = SyncRules.workspace(backendSettings.baseUrl, session.profile.id)
        return !getSharedPreferences("doctor_unlock", Context.MODE_PRIVATE).getBoolean(workspaceId, false)
    }

    private fun workspaceFor(session: AuthSession?): PatientWorkspace = synchronized(workspaces) {
        val offline = session == null || session.offline
        val id = if (offline) "offline" else SyncRules.workspace(backendSettings.baseUrl, requireNotNull(session).profile.id)
        val cacheKey = if (offline) "offline" else requireNotNull(session).sessionId
        workspaces.getOrPut(cacheKey) {
            val expected = session?.sessionId
            val guard = {
                check(auth.session.value?.let { it.sessionId == expected && canSync(it) } == true) {
                    "当前账号不可同步，请登录并解锁工作区"
                }
            }
            PatientWorkspace(this, id, if (offline) null else auth.boundToSession(requireNotNull(expected)), guard,
                actorId = session?.profile?.id ?: "offline")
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
