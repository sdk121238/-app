package com.example.vitiligo.presentation

import android.icu.text.Transliterator
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import com.example.vitiligo.data.local.PatientListStatus
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.coroutines.delay

enum class PatientListFilter(val label: String) {
    ALL("全部"), DUE("今日到期"), OVERDUE("逾期"), NEW_LESIONS("新病灶"),
}

internal val patientListZone: ZoneId = ZoneId.of("Asia/Shanghai")

@Composable
internal fun rememberPatientListToday(): LocalDate = produceState(LocalDate.now(patientListZone)) {
    while (true) {
        value = LocalDate.now(patientListZone)
        delay(60_000)
    }
}.value

class PatientListEntry internal constructor(val patient: Patient, pinyin: String) {
    val systemNumber = patient.systemNumber
    private val phoneLast4 = PatientDetails.phoneLast4(patient.phoneNumber)
    private val pinyinWords = pinyin.split(' ').map(::normalizePatientQuery).filter(String::isNotEmpty)
    private val fullPinyin = pinyinWords.joinToString("")
    private val initials = pinyinWords.map { it.first() }.joinToString("")

    fun matches(query: String): Boolean = query.trim().let { matches(it, normalizePatientQuery(it)) }

    internal fun matches(query: String, normalizedQuery: String): Boolean =
        patient.name.contains(query, ignoreCase = true) ||
            patient.hospitalChartNumber?.contains(query, ignoreCase = true) == true ||
            phoneLast4 == query ||
            (normalizedQuery.isNotEmpty() &&
                (systemNumber.substringAfter('-').contains(normalizedQuery, ignoreCase = true) ||
                    (normalizedQuery.startsWith("p") && normalizedQuery.length > 1 &&
                        systemNumber.replace("-", "").startsWith(normalizedQuery, ignoreCase = true)) ||
                    fullPinyin.contains(normalizedQuery) || initials.startsWith(normalizedQuery)))
}

internal fun normalizePatientQuery(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).lowercase(Locale.ROOT)
        .filter { it in 'a'..'z' || it in '0'..'9' }

fun List<Patient>.buildSearchIndex(): List<PatientListEntry> =
    if (Build.VERSION.SDK_INT >= 29) PatientPinyin.index(this) else map { PatientListEntry(it, "") }

@RequiresApi(29)
private object PatientPinyin {
    fun index(patients: List<Patient>): List<PatientListEntry> {
        val transliterator = Transliterator.getInstance("Han-Latin")
        return patients.map { PatientListEntry(it, transliterator.transliterate(it.name)) }
    }
}

internal fun PatientListStatus?.followUpFilter(today: LocalDate): PatientListFilter? {
    val date = this?.dueAt?.let(::patientListDate)
    return when {
        date == null -> null
        date < today -> PatientListFilter.OVERDUE
        date == today -> PatientListFilter.DUE
        else -> null
    }
}

internal fun patientListOrder(today: LocalDate): Comparator<Pair<PatientListEntry, PatientListStatus>> =
    compareBy(
        { (_, status) -> when (status.followUpFilter(today)) {
            PatientListFilter.OVERDUE -> 0
            PatientListFilter.DUE -> 1
            else -> 2
        } },
        { (_, status) -> status.dueAt.takeIf { status.followUpFilter(today) == PatientListFilter.OVERDUE } },
        { (_, status) -> status.lastVisitAt == null },
        { (_, status) -> status.lastVisitAt },
        { (entry, _) -> entry.patient.id },
    )

private val patientDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private fun patientListDate(timestamp: Long): LocalDate =
    Instant.ofEpochMilli(timestamp).atZone(patientListZone).toLocalDate()

internal fun patientDueDateLabel(timestamp: Long): String = patientListDate(timestamp).format(patientDateFormat)

/** 用自然日显示逾期时长，与列表筛选采用同一时区。 */
internal fun PatientListStatus.followUpLabel(today: LocalDate): String? = patientFollowUpLabel(dueAt, today)

internal fun patientFollowUpLabel(dueAt: Long?, today: LocalDate): String? {
    val date = dueAt?.let(::patientListDate) ?: return null
    return when {
        date < today -> "逾期 ${ChronoUnit.DAYS.between(date, today)} 天"
        date == today -> "今日到期"
        else -> null
    }
}

internal fun patientLastShotLabel(lastShotAt: Long?, today: LocalDate): String {
    val date = lastShotAt?.let(::patientListDate) ?: return "暂无拍摄"
    return when (val days = ChronoUnit.DAYS.between(date, today)) {
        0L -> "今天"
        else -> if (days > 0) "${date.format(DateTimeFormatter.ofPattern("MM-dd"))} · $days 天前" else date.format(patientDateFormat)
    }
}

internal fun patientAgeLabel(birthDate: String?, birthYearMonth: String?, today: LocalDate): String? {
    if (birthDate != null) {
        val date = runCatching { LocalDate.parse(birthDate) }.getOrNull()
            ?.takeIf { it.year in 1..9999 && it <= today } ?: return null
        val age = Period.between(date, today)
        return if (age.years == 0) "${age.months} 个月" else "${age.years} 岁"
    }
    val month = birthYearMonth?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        ?.takeIf { it.year in 1..9999 } ?: return null
    val months = ChronoUnit.MONTHS.between(month, YearMonth.from(today))
    return when {
        months < 0 -> null
        months < 12 -> "约 $months 个月"
        else -> "约 ${months / 12} 岁"
    }
}

internal fun patientGenderLabel(gender: String?): String? = when (gender) {
        "MALE" -> "男"
        "FEMALE" -> "女"
        "OTHER" -> "其他"
        "UNKNOWN" -> "性别未知"
        else -> null
}

internal fun patientAttendingLabel(name: String?, unavailable: Boolean?): String? = when {
    unavailable == true -> "原主治医师已停用"
    !name.isNullOrBlank() -> "主治医生 $name"
    else -> null
}

internal fun patientIdentitySummary(patient: Patient, today: LocalDate = LocalDate.now(patientListZone)): String {
    val gender = patientGenderLabel(patient.gender)
    val birthYear = PatientDetails.birthYear(patient)?.let { "${it}年出生" }
    val age = patientAgeLabel(patient.birthDate, patient.birthYearMonth, today)
    val phone = PatientDetails.phoneLast4(patient.phoneNumber)?.let { "电话尾号 $it" }
    return listOfNotNull(gender, birthYear, age, phone).joinToString(" · ")
}
