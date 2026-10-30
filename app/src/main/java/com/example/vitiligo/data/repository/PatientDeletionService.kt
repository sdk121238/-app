/** 患者删除用例：事务内清除关联数据，提交后清理应用私有目录中已关联的照片。 */
package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.data.local.VitiligoDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PatientDeletionService(private val database: VitiligoDatabase, private val capturesDirectory: File) {
    /** 返回未能清除的照片数；数据库失败会抛出异常，事务自动回滚，照片不会提前删除。 */
    suspend fun delete(patientId: String): Int = withContext(Dispatchers.IO) {
        require(patientId.isNotBlank())
        val paths = database.withTransaction {
            val dao = database.patients()
            val images = dao.imagePathsForPatient(patientId).distinct()
            dao.deletePatientTasks(patientId)
            dao.deletePatientCaptures(patientId)
            dao.deletePatientLesions(patientId)
            dao.deletePatient(patientId)
            images
        }
        val root = capturesDirectory.canonicalFile.toPath()
        paths.count { path ->
            // 仅删除 captures 目录内的普通文件，禁止损坏的数据库路径越界删除其他文件。
            runCatching {
                val file = File(path).canonicalFile
                !file.toPath().startsWith(root) || (file.exists() && (!file.isFile || !file.delete()))
            }.getOrDefault(true)
        }
    }
}
