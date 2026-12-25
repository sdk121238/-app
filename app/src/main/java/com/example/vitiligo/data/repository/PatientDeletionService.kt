/** 患者删除用例：事务内清除关联数据，提交后清理应用私有目录中已关联的照片。 */
package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.data.local.VitiligoDatabase
import com.example.vitiligo.data.local.deleteUnreferencedCapturePhoto
import com.example.vitiligo.data.local.deletePatientData
import com.example.vitiligo.data.local.ClinicAudit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 在线和离线工作区共用的删除接口，返回未能清理的照片数量。 */
fun interface PatientDeletion {
    suspend fun delete(patientId: String): Int
}

class PatientDeletionService(private val database: VitiligoDatabase, private val capturesDirectory: File,
    private val actorId: String = "offline") : PatientDeletion {
    /** 返回未能清除的照片数；数据库失败会抛出异常，事务自动回滚，照片不会提前删除。 */
    override suspend fun delete(patientId: String): Int = withContext(Dispatchers.IO) {
        require(patientId.isNotBlank())
        val paths = database.withTransaction {
            val dao = database.patients()
            if (dao.get(patientId) != null) {
                database.clinic().insertAudit(ClinicAudit(UUID.randomUUID().toString(), actorId,
                    "PATIENT_DELETED", patientId, System.currentTimeMillis()))
            }
            database.clinic().deletePatientData(patientId)
            val images = (dao.imagePathsForPatient(patientId) + dao.draftImagePathsForPatient(patientId)).distinct()
            dao.deletePatientTasks(patientId)
            dao.deletePatientDrafts(patientId)
            dao.deletePatientCaptures(patientId)
            dao.deletePatientLesions(patientId)
            dao.deletePatient(patientId)
            images
        }
        database.withTransaction {
            // 其他患者、已完成记录或新草稿仍引用的照片必须保留。
            val references = database.captures().imagePaths() + database.drafts().imagePaths() +
                com.example.vitiligo.data.sync.ConflictBackups(database).imagePaths()
            paths.count { !deleteUnreferencedCapturePhoto(capturesDirectory, it, references) }
        }
    }
}
