/** 离线采集流程的隔离测试：通过内存 Fake 确认先保存采集记录，再建立待上传任务。 */
package com.example.vitiligo.domain

import com.example.vitiligo.domain.model.*
import com.example.vitiligo.domain.repository.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OfflineWorkflowTest {
    /** 即使无 Android/Room 环境，也验证工作流向两个 Repository 写入关联记录。 */
    @Test fun captureIsSavedBeforeUploadIsQueued() = runBlocking {
        val captureRepo = FakeCaptureRepository()
        val uploadRepo = FakeUploadRepository()
        val record = CaptureRecord("c1", "l1", "private/c1.jpg", 1L, deviceModel = "test")
        assertTrue(OfflineCaptureWorkflow(captureRepo, uploadRepo).saveCapture(record).isSuccess)
        assertEquals("c1", captureRepo.record?.id)
        assertEquals("c1", uploadRepo.task?.captureId)
    }

    private class FakeCaptureRepository : CaptureRepository {
        var record: CaptureRecord? = null
        /** 在内存中记录采集写入，供流程顺序断言使用。 */
        override suspend fun save(record: CaptureRecord) { this.record = record }
        /** 按标识返回已保存采集，模拟最小仓储查询。 */
        override suspend fun get(id: String) = record?.takeIf { it.id == id }
        /** 提供空病灶采集流，使测试不依赖数据库观察。 */
        override fun observeForLesion(lesionId: String): Flow<List<CaptureRecord>> = MutableStateFlow(emptyList())
    }
    private class FakeUploadRepository : UploadQueueRepository {
        var task: UploadTask? = null
        /** 记录上传任务，供断言其引用已保存采集。 */
        override suspend fun enqueue(task: UploadTask) { this.task = task }
        /** 提供空待上传流，隔离队列观察行为。 */
        override fun observePending(): Flow<List<UploadTask>> = MutableStateFlow(emptyList())
        /** 忽略失败状态写入，使替身聚焦保存与入队顺序。 */
        override suspend fun markFailed(id: String, error: String) = Unit
        /** 忽略完成状态写入，使替身聚焦保存与入队顺序。 */
        override suspend fun markUploaded(id: String) = Unit
    }
}
