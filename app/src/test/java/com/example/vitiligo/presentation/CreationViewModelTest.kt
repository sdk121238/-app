/** 创建操作回归测试：挂起中的写入不重复提交，提交后报错的重试复用同一实体 ID。 */
package com.example.vitiligo.presentation

import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.repository.LesionRepository
import com.example.vitiligo.domain.repository.PatientRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import org.junit.After

@OptIn(ExperimentalCoroutinesApi::class)
class CreationViewModelTest {
    // 在 runTest 启动前替换 Main，等其退出和清理完成后再恢复，避免触发 JVM 中的 Android Looper 桩。
    private val dispatcher = StandardTestDispatcher(TestCoroutineScheduler())
    @Before fun setMainDispatcher() { Dispatchers.setMain(dispatcher) }
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    @Test fun patientWriteStaysBusyWithoutAnActiveScreenAndRejectsDuplicateSubmission() = runTest {
            val gate = CompletableDeferred<Unit>()
            var calls = 0
            val repo = PatientStore { calls++; gate.await() }
            val vm = PatientViewModel(repo)
            // 不需要任何界面收集者，写入仍属于 ViewModel 的生命周期。
            vm.createPatient("张女士")
            runCurrent()
            assertTrue(vm.creation.value.saving)
            vm.clearCreationFeedback()
            vm.createPatient("张女士")
            runCurrent()
            assertEquals(1, calls)
            gate.complete(Unit)
            runCurrent()
            assertFalse(vm.creation.value.saving)
            assertNotNull(vm.creation.value.completedId)
            assertEquals(1, repo.records.size)
    }

    @Test fun patientRetryAfterCommittedWriteReusesId() = runTest {
            var attempt = 0
            val repo = PatientStore { if (attempt++ == 0) error("提交后返回失败") }
            val vm = PatientViewModel(repo)
            vm.createPatient("李先生")
            runCurrent()
            assertNotNull(vm.creation.value.error)
            val originalId = repo.records.keys.single()
            vm.clearCreationFeedback()
            vm.createPatient("李先生")
            runCurrent()
            assertEquals(originalId, vm.creation.value.completedId)
            assertEquals(1, repo.records.size)
    }

    @Test fun lesionRetryReusesIdAndKeepsPatientOwnership() = runTest {
            var attempt = 0
            val records = linkedMapOf<String, Lesion>()
            val repo = object : LesionRepository {
                override suspend fun save(lesion: Lesion) {
                    records[lesion.id] = lesion
                    if (attempt++ == 0) error("提交后返回失败")
                }
                override suspend fun get(id: String) = records[id]
                override fun observeForPatient(patientId: String) = MutableStateFlow(emptyList<Lesion>())
            }
            val vm = LesionViewModel(repo, "patient-a")
            vm.create("左手背")
            runCurrent()
            assertNotNull(vm.creation.value.error)
            val originalId = records.keys.single()
            vm.clearCreationFeedback()
            vm.create("左手背")
            runCurrent()
            assertEquals(originalId, vm.creation.value.completedId)
            assertEquals(1, records.size)
            assertEquals("patient-a", records.values.single().patientId)
    }

    /** 模拟数据库已经写入，但后续返回错误；重试必须以同一主键 upsert。 */
    private class PatientStore(private val afterWrite: suspend () -> Unit) : PatientRepository {
        val records = linkedMapOf<String, Patient>()
        override suspend fun save(patient: Patient) { records[patient.id] = patient; afterWrite() }
        override suspend fun get(id: String) = records[id]
        override fun observeAll() = MutableStateFlow(emptyList<Patient>())
    }
}
