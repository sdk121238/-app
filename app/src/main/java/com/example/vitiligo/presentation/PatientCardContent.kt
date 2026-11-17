package com.example.vitiligo.presentation

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import java.time.LocalDate

/** 卡片只接收可展示的身份信息，年龄在读取档案后计算。 */
internal data class PatientCardProfile(
    val age: String?,
    val gender: String?,
    val chartNumber: String?,
    val phoneLast4: String?,
    val attending: String?,
) {
    val demographics: String get() = listOfNotNull(age, gender).joinToString(" · ")
}

internal fun Patient.cardProfile(
    today: LocalDate,
    attending: String? = patientAttendingLabel(attendingDoctorName, attendingDoctorUnavailable),
) = PatientCardProfile(
    age = patientAgeLabel(birthDate, birthYearMonth, today),
    gender = patientGenderLabel(gender),
    chartNumber = hospitalChartNumber?.takeIf(String::isNotBlank),
    phoneLast4 = PatientDetails.phoneLast4(phoneNumber),
    attending = attending,
)

/** 姓名和年龄独占一组，操作入口统一放在右侧。 */
@Composable
internal fun PatientCardHeading(
    name: String,
    profile: PatientCardProfile,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Surface(Modifier.size(44.dp), shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.primaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                AppGlyph(Glyph.PATIENT, Modifier.size(22.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            PatientCardDemographics(profile)
        }
        trailing?.invoke()
    }
}

@Composable
internal fun PatientCardDemographics(profile: PatientCardProfile) {
    if (profile.demographics.isNotEmpty()) {
        Text(profile.demographics, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 各字段独立换行，窄屏和长号码也能保留完整信息。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PatientCardFacts(profile: PatientCardProfile, lesionCount: Int? = null) {
    val facts = listOfNotNull(
        profile.chartNumber?.let { "医院病历号 $it" },
        profile.phoneLast4?.let { "电话尾号 $it" },
        lesionCount?.let { "$it 处病灶" },
        profile.attending,
    )
    if (facts.isNotEmpty()) {
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 2,
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            facts.forEach { fact ->
                Text(fact, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
