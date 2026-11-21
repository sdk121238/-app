package com.example.vitiligo.data.sync

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import com.example.vitiligo.data.local.LesionDao
import com.example.vitiligo.data.local.LesionEntity
import com.example.vitiligo.data.local.PatientDao
import com.example.vitiligo.data.local.PatientEntity
import com.example.vitiligo.data.local.VitiligoDatabase
import com.example.vitiligo.data.remote.*
import com.example.vitiligo.data.repository.*
import java.io.File

/** 数据库、照片、草稿和游标共用同一工作区；旧离线空间保持原名称，无破坏式迁移。 */
class PatientWorkspace(
    context: Context,
    val id: String,
    api: ApiExecutor?,
    checkSession: () -> Unit,
    actorId: String = "offline",
) {
    val directory = if (id == "offline") File(context.filesDir, "captures") else File(context.filesDir, "workspaces/$id/captures")
    val database = Room.databaseBuilder(context, VitiligoDatabase::class.java,
        if (id == "offline") "vitiligo-v1.db" else "vitiligo-$id.db")
        .addMigrations(VitiligoDatabase.MIGRATION_1_2, VitiligoDatabase.MIGRATION_2_3,
            VitiligoDatabase.MIGRATION_3_4, VitiligoDatabase.MIGRATION_4_5,
            VitiligoDatabase.MIGRATION_5_6, VitiligoDatabase.MIGRATION_6_7, VitiligoDatabase.MIGRATION_7_8,
            VitiligoDatabase.MIGRATION_8_9, VitiligoDatabase.MIGRATION_9_10, VitiligoDatabase.MIGRATION_10_11).build()
    val clinic = ClinicService(database, actorId)
    val patients = RoomPatientRepository(object : PatientDao by database.patients() {
        /** 在同一事务保存本机病例和审计。 */
        override suspend fun upsert(entity: PatientEntity) = database.withTransaction {
            val dao = database.patients()
            val action = if (dao.get(entity.id) == null) "PATIENT_CREATED" else "PATIENT_UPDATED"
            dao.upsert(entity)
            clinic.log(action, entity.id)
        }
    }, database)
    val lesions = RoomLesionRepository(object : LesionDao by database.lesions() {
        /** 在同一事务保存本机病灶和审计。 */
        override suspend fun upsert(entity: LesionEntity) = database.withTransaction {
            val dao = database.lesions()
            val action = if (dao.get(entity.id) == null) "LESION_CREATED" else "LESION_UPDATED"
            dao.upsert(entity)
            clinic.log(action, entity.id)
        }
    })
    val captures = RoomCaptureRepository(database.captures())
    val uploads = RoomUploadQueueRepository(database.uploads())
    val drafts = CaptureDraftService(database, directory, actorId = actorId)
    val sync = api?.let { WorkspaceSync(database, directory, it, checkSession) }
    private val localDeletion = PatientDeletionService(database, directory, actorId)
    val patientDeletion = PatientDeletion { patientId -> sync?.deletePatient(patientId) { localDeletion.delete(patientId) }
        ?: localDeletion.delete(patientId) }
}

