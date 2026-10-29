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
import java.util.UUID

class PatientViewModel(private val repository: PatientRepository) : ViewModel() {
    val patients: StateFlow<List<Patient>> = repository.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** 忽略空白姓名，生成本地唯一 ID 与创建时间后通过 Repository 持久化。 */
    fun addPatient(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            repository.save(Patient(UUID.randomUUID().toString(), name.trim(), createdAt = now))
        }
    }
}
