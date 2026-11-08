/** 患者列表状态与创建用例的 UI 层适配器；ViewModel 生命周期内持续订阅本地患者变更。 */
package com.example.vitiligo.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import com.example.vitiligo.domain.repository.PatientRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

class PatientViewModel(private val repository: PatientRepository) : ViewModel() {
    val patients: StateFlow<List<Patient>> = repository.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val creationState = MutableStateFlow(CreationUiState())
    val creation = creationState.asStateFlow()
    private var pendingPatient: Patient? = null
    private var pendingIsEdit = false

    /** 保留旧接口；创建工作属于 ViewModel，而非可能在旋转时销毁的 Composable。 */
    fun addPatient(name: String) = createPatient(name)

    /** 校验并保存新建或编辑的患者资料，保留失败重试所需的患者标识。 */
    fun createPatient(name: String, phoneNumber: String? = null, gender: String? = null,
        birthYearMonth: String? = null, attendingDoctorId: String? = null, existing: Patient? = null) {
        if (name.isBlank() || creationState.value.saving) return
        val patient = try {
            val base = existing ?: pendingPatient?.takeUnless { pendingIsEdit }
                ?: Patient(UUID.randomUUID().toString(), name.trim(), createdAt = System.currentTimeMillis())
            val normalizedPhone = PatientDetails.normalizePhoneNumber(phoneNumber)
            val birthday = base.birthDate?.takeIf { it.take(7) == birthYearMonth }
            val errors = PatientDetails.validate(name.trim(), normalizedPhone, gender, birthYearMonth, attendingDoctorId, birthday)
            require(errors.isEmpty()) { errors.values.first() }
            base.copy(name = name.trim(), phoneNumber = normalizedPhone, gender = gender, birthYearMonth = birthYearMonth,
                attendingDoctorId = attendingDoctorId,
                // 改到不同月份或清空年月时，同时清空旧完整生日，遵循后端两个字段的一致性规则。
                birthDate = birthday, updatedAt = System.currentTimeMillis())
        } catch (error: Exception) {
            creationState.value = CreationUiState(error = error.message ?: "请检查填写的资料")
            return
        }
        pendingPatient = patient
        pendingIsEdit = existing != null
        creationState.value = CreationUiState(saving = true)
        viewModelScope.launch {
            try {
                repository.save(patient)
                pendingPatient = null
                creationState.value = CreationUiState(completedId = patient.id)
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) { creationState.value = CreationUiState(error = "创建失败：${error.message ?: "请重试"}") }
        }
    }

    /** 非保存期间清除成功或错误反馈，供下一次打开表单使用。 */
    fun clearCreationFeedback() {
        if (!creationState.value.saving) creationState.value = CreationUiState()
    }
}
