package com.example.vitiligo.domain

import com.example.vitiligo.domain.model.Lesion
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import com.example.vitiligo.domain.model.lesionOrdinals
import org.junit.Assert.*
import org.junit.Test

class PatientIdentificationTest {
    @Test fun sameNamePatientsHaveDifferentChartNumbersThatSurviveEdits() {
        val first = Patient("first", "王芳", createdAt = 1)
        val second = first.copy(id = "second")
        assertNotEquals(first.clinicRecordNumber, second.clinicRecordNumber)
        assertEquals(first.clinicRecordNumber, first.copy(name = "王丽", updatedAt = 8).clinicRecordNumber)
    }

    @Test fun summaryUsesOnlyTheBirthYearAndLastFourPhoneDigits() {
        val patient = Patient("p", "王芳", "1990-06-30", 1, phoneNumber = "+8613800001234")
        assertEquals(1990, PatientDetails.birthYear(patient))
        assertEquals("1234", PatientDetails.phoneLast4(patient.phoneNumber))
        assertNull(PatientDetails.phoneLast4("123"))
        assertNull(PatientDetails.birthYear(patient.copy(birthDate = "1990-02-30")))
    }

    @Test fun lesionNumbersPreferStoredOrdinalsAndBreakCreationTiesById() {
        val first = Lesion("a", "p", "手", createdAt = 1, updatedAt = 50)
        val second = Lesion("b", "p", "脸", createdAt = 1, updatedAt = 10)
        assertEquals(mapOf("a" to 1, "b" to 2), lesionOrdinals(listOf(second, first)))
        assertEquals(mapOf("b" to 4), lesionOrdinals(listOf(second.copy(ordinal = 4))))
    }
}
