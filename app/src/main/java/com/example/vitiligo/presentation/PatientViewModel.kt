/** 患者列表状态与创建用例的 UI 层适配器；ViewModel 生命周期内持续订阅本地患者变更。 */
package com.example.vitiligo.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.vitiligo.domain.model.Patient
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

    /** 保留旧接口；创建工作属于 ViewModel，而非可能在旋转时销毁的 Composable。 */
    fun addPatient(name: String) = createPatient(name)

    fun createPatient(name: String) {
        if (name.isBlank() || creationState.value.saving) return
        val patient = pendingPatient?.copy(name = name.trim())
            ?: Patient(UUID.randomUUID().toString(), name.trim(), createdAt = System.currentTimeMillis())
        pendingPatient = patient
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

    fun clearCreationFeedback() {
        if (!creationState.value.saving) creationState.value = CreationUiState()
    }
}
