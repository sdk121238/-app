package com.example.vitiligo.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Workspace-only state, independent of patient replacements during sync. */
@Entity(tableName = "patient_archives")
data class PatientArchive(@PrimaryKey val patientId: String)

/** Editable hospital identifier, stored separately from backend-owned patient fields. */
@Entity(tableName = "patient_chart_numbers")
data class PatientChartNumber(@PrimaryKey val patientId: String, val hospitalChartNumber: String)

data class PatientWithChartNumber(@Embedded val patient: PatientEntity, val hospitalChartNumber: String?) {
    fun toDomain() = patient.toDomain().copy(hospitalChartNumber = hospitalChartNumber)
}

/** A number stays reserved when a lesion is removed and restored. */
@Entity(tableName = "lesion_ordinals", indices = [Index(value = ["patientId", "ordinal"], unique = true)])
data class LesionOrdinal(@PrimaryKey val lesionId: String, val patientId: String, val ordinal: Int)

data class PatientListStatus(
    val patientId: String,
    val lastVisitAt: Long?,
    val dueAt: Long?,
    val archived: Boolean,
    val hasNewLesions: Boolean,
)
