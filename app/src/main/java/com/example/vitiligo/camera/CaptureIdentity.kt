package com.example.vitiligo.camera

import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails

data class CaptureIdentity internal constructor(
    val patientName: String,
    val systemNumber: String,
    val hospitalChartNumber: String?,
    val phoneLast4: String?,
    val lesionNumber: Int?,
    val bodySite: String,
) {
    val lesionLabel: String get() = lesionNumber?.let { "病灶 $it · $bodySite" } ?: bodySite
    val patientDetails: List<String> get() = listOfNotNull(
        phoneLast4?.let { "电话尾号 $it" },
        hospitalChartNumber?.let { "医院病历号 $it" },
        "系统编号 $systemNumber",
    )
    val contextLabel: String get() = (listOf(patientName, lesionLabel) + patientDetails).joinToString(" · ")
}

internal fun Patient.captureIdentity(lesionNumber: Int?, bodySite: String) =
    CaptureIdentity(name, systemNumber, hospitalChartNumber?.takeIf { it.isNotBlank() },
        PatientDetails.phoneLast4(phoneNumber), lesionNumber, bodySite)
