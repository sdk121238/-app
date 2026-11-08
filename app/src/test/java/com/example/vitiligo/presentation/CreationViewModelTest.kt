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
    /** 用测试调度器替换主线程，让 ViewModel 在 JVM 中运行。 */
    @Before fun setMainDispatcher() { Dispatchers.setMain(dispatcher) }
    /** 恢复主线程调度器，避免影响其他测试。 */
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    /** 验证无界面订阅时写入仍保持忙碌状态并拦截重复提交。 */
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

    /** 验证已落盘但回报失败后的患者重试复用原标识。 */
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

    /** 验证病灶重试复用原标识，且不改变所属患者。 */
    @Test fun lesionRetryReusesIdAndKeepsPatientOwnership() = runTest {
            var attempt = 0
            val records = linkedMapOf<String, Lesion>()
            val repo = object : LesionRepository {
                /** 保存病灶后模拟首次回报失败，检验重试是否重复创建。 */
                override suspend fun save(lesion: Lesion) {
                    records[lesion.id] = lesion
                    if (attempt++ == 0) error("提交后返回失败")
                }
                /** 按标识读取内存病灶，供重试后的身份断言。 */
                override suspend fun get(id: String) = records[id]
                /** 提供空病灶流，隔离界面订阅与写入测试。 */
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

    /** 验证编辑保留患者标识，修改出生年月时清除旧完整生日。 */
    @Test fun patientEditPreservesIdAndClearsFullBirthdayWhenMonthChanges() = runTest {
        val repo = PatientStore { }
        val original = Patient("existing", "原名", birthDate = "1990-06-15", createdAt = 1, birthYearMonth = "1990-06")
        val vm = PatientViewModel(repo)
        vm.createPatient("新名", "+8613800000000", "FEMALE", "1991-07", existing = original)
        runCurrent()
        val saved = repo.records.getValue("existing")
        assertEquals("1991-07", saved.birthYearMonth)
        assertNull(saved.birthDate)
        assertEquals("+8613800000000", saved.phoneNumber)
        assertEquals("FEMALE", saved.gender)
        assertEquals(1L, saved.createdAt)
    }

    /** 验证非法患者资料在进入存储之前即被拒绝。 */
    @Test fun invalidPatientDetailsNeverReachStorage() = runTest {
        val repo = PatientStore { }
        val vm = PatientViewModel(repo)
        vm.createPatient("测试", "invalid", birthYearMonth = "2000-99")
        runCurrent()
        assertTrue(repo.records.isEmpty())
        assertNotNull(vm.creation.value.error)
    }

    /** 模拟数据库已经写入，但后续返回错误；重试必须以同一主键 upsert。 */
    private class PatientStore(private val afterWrite: suspend () -> Unit) : PatientRepository {
        val records = linkedMapOf<String, Patient>()
        /** 先保存患者再执行故障钩子，模拟已提交但调用方收到异常。 */
        override suspend fun save(patient: Patient) { records[patient.id] = patient; afterWrite() }
        /** 按标识读取已写入患者，检查重试是否仍指向同一记录。 */
        override suspend fun get(id: String) = records[id]
        /** 提供空患者流，使测试聚焦创建与编辑的写入行为。 */
        override fun observeAll() = MutableStateFlow(emptyList<Patient>())
    }
}
