/** Repository 的 Room 实现：将数据库实体映射回领域对象，向上层隐藏 DAO 与表结构细节。 */
package com.example.vitiligo.data.repository

import androidx.room.withTransaction
import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import com.example.vitiligo.domain.repository.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 患者存储适配器。 */
class RoomPatientRepository(private val dao: PatientDao, private val database: VitiligoDatabase) : PatientRepository {
    /** 持久化患者领域对象，供后续读取与同步使用。 */
    override suspend fun save(patient: Patient) = database.withTransaction {
        dao.upsert(patient.toEntity())
        val chart = patient.hospitalChartNumber?.trim()?.takeIf(String::isNotEmpty)
        if (chart == null) dao.deleteChartNumber(patient.id) else dao.saveChartNumber(PatientChartNumber(patient.id, chart))
    }
    /** 按标识读取单条患者，不存在时返回空值。 */
    override suspend fun get(id: String) = dao.getWithChartNumber(id)?.toDomain()
    fun observe(id: String): Flow<Patient?> = dao.observeWithChartNumber(id).map { it?.toDomain() }
    /** 订阅患者列表，数据变化后推送最新排序结果。 */
    override fun observeAll(): Flow<List<Patient>> = dao.observeAllWithChartNumbers().map { rows -> rows.map { it.toDomain() } }
}

/** 病灶存储适配器。 */
class RoomLesionRepository(private val dao: LesionDao) : LesionRepository {
    /** 持久化病灶领域对象，供后续读取与同步使用。 */
    override suspend fun save(lesion: Lesion) = dao.upsert(lesion.toEntity())
    /** 按标识读取单条病灶，不存在时返回空值。 */
    override suspend fun get(id: String) = dao.get(id)?.toDomain()
    /** 订阅指定患者的病灶，按最近更新时间展示。 */
    override fun observeForPatient(patientId: String): Flow<List<Lesion>> = dao.observeForPatient(patientId).map { list -> list.map { it.toDomain() } }
}

/** 采集与分析结果存储适配器。 */
class RoomCaptureRepository(private val dao: CaptureDao) : CaptureRepository {
    /** 持久化采集领域对象，供后续读取与同步使用。 */
    override suspend fun save(record: CaptureRecord) = dao.upsert(record.toEntity())
    /** 按标识读取单条采集，不存在时返回空值。 */
    override suspend fun get(id: String) = dao.get(id)?.toDomain()
    /** 订阅指定病灶的采集历史，按拍摄时间倒序展示。 */
    override fun observeForLesion(lesionId: String): Flow<List<CaptureRecord>> = dao.observeForLesion(lesionId).map { list -> list.map { it.toDomain() } }
}

/** 离线同步队列存储适配器。 */
class RoomUploadQueueRepository(private val dao: UploadTaskDao) : UploadQueueRepository {
    /** 保存待上传任务，使采集稍后可以继续同步。 */
    override suspend fun enqueue(task: UploadTask) = dao.upsert(task.toEntity())
    /** 订阅待处理及失败任务，供队列展示与重试使用。 */
    override fun observePending(): Flow<List<UploadTask>> = dao.observePending().map { list -> list.map { it.toDomain() } }
    /** 记录上传错误并增加尝试次数，供后续重试和提示使用。 */
    override suspend fun markFailed(id: String, error: String) = dao.markFailed(id, error)
    /** 标记上传完成并清除上次错误。 */
    override suspend fun markUploaded(id: String) = dao.markUploaded(id)
}
