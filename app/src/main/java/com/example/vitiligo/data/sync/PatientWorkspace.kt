package com.example.vitiligo.data.sync

import android.content.Context
import androidx.room.Room
import com.example.vitiligo.data.local.VitiligoDatabase
import com.example.vitiligo.data.remote.*
import com.example.vitiligo.data.repository.*
import java.io.File

/** 数据库、照片、草稿和游标共用同一工作区；旧离线空间保持原名称，无破坏式迁移。 */
class PatientWorkspace(context: Context, val id: String, api: ApiExecutor?, checkSession: () -> Unit) {
    val directory = if (id == "offline") File(context.filesDir, "captures") else File(context.filesDir, "workspaces/$id/captures")
    val database = Room.databaseBuilder(context, VitiligoDatabase::class.java,
        if (id == "offline") "vitiligo-v1.db" else "vitiligo-$id.db")
        .addMigrations(VitiligoDatabase.MIGRATION_1_2, VitiligoDatabase.MIGRATION_2_3,
            VitiligoDatabase.MIGRATION_3_4, VitiligoDatabase.MIGRATION_4_5,
            VitiligoDatabase.MIGRATION_5_6).build()
    val patients = RoomPatientRepository(database.patients())
    val lesions = RoomLesionRepository(database.lesions())
    val captures = RoomCaptureRepository(database.captures())
    val uploads = RoomUploadQueueRepository(database.uploads())
    val drafts = CaptureDraftService(database, directory)
    val sync = api?.let { WorkspaceSync(database, directory, it, checkSession) }
    private val localDeletion = PatientDeletionService(database, directory)
    val patientDeletion = PatientDeletion { patientId -> sync?.deletePatient(patientId) { localDeletion.delete(patientId) }
        ?: localDeletion.delete(patientId) }
}

