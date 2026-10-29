/** Repository 的 Room 实现：将数据库实体映射回领域对象，向上层隐藏 DAO 与表结构细节。 */
package com.example.vitiligo.data.repository

import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import com.example.vitiligo.domain.repository.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 患者存储适配器。 */
class RoomPatientRepository(private val dao: PatientDao) : PatientRepository {
    override suspend fun save(patient: Patient) = dao.upsert(patient.toEntity())
    override suspend fun get(id: String) = dao.get(id)?.toDomain()
    override fun observeAll(): Flow<List<Patient>> = dao.observeAll().map { list -> list.map { it.toDomain() } }
}

/** 病灶存储适配器。 */
class RoomLesionRepository(private val dao: LesionDao) : LesionRepository {
    override suspend fun save(lesion: Lesion) = dao.upsert(lesion.toEntity())
    override suspend fun get(id: String) = dao.get(id)?.toDomain()
    override fun observeForPatient(patientId: String): Flow<List<Lesion>> = dao.observeForPatient(patientId).map { list -> list.map { it.toDomain() } }
}

/** 采集与分析结果存储适配器。 */
class RoomCaptureRepository(private val dao: CaptureDao) : CaptureRepository {
    override suspend fun save(record: CaptureRecord) = dao.upsert(record.toEntity())
    override suspend fun get(id: String) = dao.get(id)?.toDomain()
    override fun observeForLesion(lesionId: String): Flow<List<CaptureRecord>> = dao.observeForLesion(lesionId).map { list -> list.map { it.toDomain() } }
}

/** 离线同步队列存储适配器。 */
class RoomUploadQueueRepository(private val dao: UploadTaskDao) : UploadQueueRepository {
    override suspend fun enqueue(task: UploadTask) = dao.upsert(task.toEntity())
    override fun observePending(): Flow<List<UploadTask>> = dao.observePending().map { list -> list.map { it.toDomain() } }
    override suspend fun markFailed(id: String, error: String) = dao.markFailed(id, error)
    override suspend fun markUploaded(id: String) = dao.markUploaded(id)
}
