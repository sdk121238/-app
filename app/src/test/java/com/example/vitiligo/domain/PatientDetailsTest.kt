package com.example.vitiligo.domain

import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class PatientDetailsTest {
    /** 固定测试时刻，避免年龄断言随运行日期变化。 */
    private fun clock(value: String) = Clock.fixed(Instant.parse(value), ZoneOffset.UTC)
    private val now = clock("2026-11-05T12:00:00Z")

    /** 验证仅出生年月时按上海月份边界更新年龄，无需持久化年龄。 */
    @Test fun ageChangesAtShanghaiMonthBoundaryWithoutPersistingAge() {
        val patient = Patient("p", "测试", createdAt = 1, birthYearMonth = "2000-11")
        assertEquals(25, PatientDetails.ageYears(patient, clock("2026-10-31T15:59:59Z")))
        assertEquals(26, PatientDetails.ageYears(patient, clock("2026-10-31T16:00:00Z")))
    }

    /** 验证完整生日优先，且年龄在上海时区生日当天变化。 */
    @Test fun fullBirthdayTakesPriorityAndAgeChangesOnBirthdayInShanghai() {
        val patient = Patient("p", "测试", "2000-11-05", 1, birthYearMonth = "2000-11")
        assertEquals(25, PatientDetails.ageYears(patient, clock("2026-11-04T15:59:59Z")))
        assertEquals(26, PatientDetails.ageYears(patient, clock("2026-11-04T16:00:00Z")))
        assertNull(PatientDetails.ageYears(patient.copy(birthDate = "2026-02-30"), now))
        assertNull(PatientDetails.ageYears(patient.copy(birthDate = "2026-11-06"), now))
        assertNull(PatientDetails.ageYears(patient.copy(birthDate = null, birthYearMonth = null), now))
        assertNull(PatientDetails.ageYears(patient.copy(birthDate = null, birthYearMonth = "2026-12"), now))
    }

    /** 验证表单允许省略可选项，并拒绝非法值及未来日期。 */
    @Test fun formAcceptsOptionalFieldsAndRejectsInvalidOrFutureValues() {
        assertTrue(PatientDetails.validate("测试", clock = now).isEmpty())
        assertTrue(PatientDetails.validate("测试", " +8613800000000 ", "OTHER", "2000-11", "11111111-1111-4111-8111-111111111111", "2000-11-05", now).isEmpty())
        val errors = PatientDetails.validate(" ", "12 34567", "male", "2026-12", "1-1-1-1-1", "2026-11-06", now)
        assertEquals(setOf("name", "phoneNumber", "gender", "birthYearMonth", "attendingDoctorId", "birthDate"), errors.keys)
        assertTrue(PatientDetails.validate("测试", birthYearMonth = "2000-10", birthDate = "2000-11-05", clock = now).containsKey("birthYearMonth"))
        for (month in listOf("2000-1", "2000-13", "0000-01", "nonsense")) assertTrue(PatientDetails.validate("测试", birthYearMonth = month, clock = now).containsKey("birthYearMonth"))
        assertTrue(PatientDetails.validate("测试", birthDate = "2000-02-30", clock = now).containsKey("birthDate"))
    }

    /** 验证空白电话可清空，内部非法字符仍保留供校验拒绝。 */
    @Test fun phoneNormalizationAllowsClearingWithoutRemovingInvalidInnerCharacters() {
        assertNull(PatientDetails.normalizePhoneNumber("  "))
        assertNull(PatientDetails.normalizePhoneNumber(null))
        assertEquals("+8613800000000", PatientDetails.normalizePhoneNumber(" +8613800000000 "))
        assertEquals("123 4567", PatientDetails.normalizePhoneNumber("123 4567"))
    }
}
