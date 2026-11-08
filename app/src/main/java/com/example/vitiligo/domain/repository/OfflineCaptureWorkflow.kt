/**
 * 离线采集用例编排：校验原图路径、保存待同步采集记录，再建立对应队列项。
 * 固定写入顺序可避免队列引用尚不存在的采集；完整跨表原子事务需要在以后统一 DAO 事务化。
 */
package com.example.vitiligo.domain.repository

import com.example.vitiligo.domain.model.*

class OfflineCaptureWorkflow(
    private val captures: CaptureRepository,
    private val uploads: UploadQueueRepository,
) {
    /** 将采集作为待上传记录保存；任何一步抛错都会转换成 Result.failure 交给调用方展示。 */
    suspend fun saveCapture(record: CaptureRecord): Result<Unit> = runCatching {
        require(record.imagePath.isNotBlank()) { "原图路径不能为空" }
        captures.save(record.copy(syncStatus = SyncStatus.PENDING))
        uploads.enqueue(UploadTask(id = "upload-${record.id}", captureId = record.id))
    }
}

/** V1 明确不联网的上传实现，避免把本地排队误报为上传成功。 */
class NoOpOfflineUploadDataSource : UploadDataSource {
    /** 明确返回未配置远端上传的失败结果，保留本地待上传状态。 */
    override suspend fun upload(task: UploadTask, record: CaptureRecord): Result<Unit> =
        Result.failure(IllegalStateException("V1 未配置远程后端，数据已保存在本地待上传队列"))
}
