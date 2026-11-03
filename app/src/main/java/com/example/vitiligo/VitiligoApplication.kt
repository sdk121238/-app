/**
 * Android 进程级入口和轻量依赖容器。
 * Room 与 Repository 采用 lazy 创建，只有首次访问时才打开数据库；OpenCV 在启动阶段初始化一次，
 * 初始化状态供标定贴打印和相机页面判断是否能调用视觉算法。
 */
package com.example.vitiligo

import android.app.Application
import androidx.room.Room
import com.example.vitiligo.data.local.VitiligoDatabase
import com.example.vitiligo.data.repository.*
import org.opencv.android.OpenCVLoader

class VitiligoApplication : Application() {
    var openCvReady: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        // 原生 OpenCV 初始化失败时保留应用可用性，由使用视觉算法的功能显示明确错误。
        openCvReady = runCatching { OpenCVLoader.initLocal() }.getOrDefault(false)
    }

    val database by lazy {
        Room.databaseBuilder(this, VitiligoDatabase::class.java, "vitiligo-v1.db")
            .addMigrations(VitiligoDatabase.MIGRATION_1_2, VitiligoDatabase.MIGRATION_2_3, VitiligoDatabase.MIGRATION_3_4)
            .build()
    }
    val patients by lazy { RoomPatientRepository(database.patients()) }
    /** 认证装配点：后续替换为后端 Repository，病例/采集页面无需复制。 */
    val auth: com.example.vitiligo.domain.auth.AuthRepository by lazy {
        com.example.vitiligo.data.auth.OfflineAuthRepository(com.example.vitiligo.data.auth.PreferencesOfflineSessionStore(this))
    }
    val lesions by lazy { RoomLesionRepository(database.lesions()) }
    val captures by lazy { RoomCaptureRepository(database.captures()) }
    val uploads by lazy { RoomUploadQueueRepository(database.uploads()) }
    val drafts by lazy { CaptureDraftService(database, java.io.File(filesDir, "captures")) }
    /** 替换具体算法只需修改装配，不让各页面直接创建算法实例。 */
    val algorithms by lazy { com.example.vitiligo.algorithms.AlgorithmModules() }
    val patientDeletion by lazy { PatientDeletionService(database, java.io.File(filesDir, "captures")) }
}
