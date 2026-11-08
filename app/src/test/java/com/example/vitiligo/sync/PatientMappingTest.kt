package com.example.vitiligo.sync

import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.data.local.toEntity
import com.example.vitiligo.data.sync.P0Mapping
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class PatientMappingTest {
    /** 构造最小患者响应，按需附加字段以覆盖缺失与清空语义。 */
    private fun baseline(extra: String = "") = JsonParser.parseString(
        """{"id":"p","name":"测试","birthDate":null,"createdAt":12,"updatedAt":34,"revision":2$extra}"""
    ).asJsonObject

    /** 验证可写字段经 Room 往返保留，展示摘要不进入持久化或创建载荷。 */
    @Test fun readAndRoomRoundTripPreserveAllWritableFieldsButDropDisplaySummary() {
        val json = baseline(""", "phoneNumber":"+8613800000000","gender":"UNKNOWN","birthYearMonth":"2000-11","attendingDoctorId":"d","age":999,"attendingDoctor":{"id":"d","displayName":"医生","unavailable":true}""")
        val patient = P0Mapping.patient(json)
        assertEquals("医生", patient.attendingDoctorName)
        assertEquals(true, patient.attendingDoctorUnavailable)
        val local = patient.toEntity().toDomain()
        assertEquals(patient.copy(attendingDoctorName = null, attendingDoctorUnavailable = null), local)
        val outbound = P0Mapping.patientCreate(local)
        for (field in listOf("phoneNumber", "gender", "birthYearMonth", "attendingDoctorId")) assertEquals(json[field], outbound[field])
        for (field in listOf("age", "attendingDoctor", "attendingDoctorName", "attendingDoctorUnavailable", "revision", "updatedAt")) assertFalse(outbound.has(field))
        assertEquals(0, P0Mapping.patientPatch(local, json).size())
    }

    /** 验证缺失与显式空字段均保留为空，不产生虚假的更新补丁。 */
    @Test fun missingAndExplicitNullFieldsStayNullWithoutFakePatch() {
        for (json in listOf(baseline(), baseline(""", "phoneNumber":null,"gender":null,"birthYearMonth":null,"attendingDoctorId":null,"age":null,"attendingDoctor":null"""))) {
            val local = P0Mapping.patient(json).toEntity().toDomain()
            assertNull(local.phoneNumber); assertNull(local.gender); assertNull(local.birthYearMonth); assertNull(local.attendingDoctorId)
            assertEquals(0, P0Mapping.patientPatch(local, json).size())
            for (field in listOf("phoneNumber", "gender", "birthYearMonth", "attendingDoctorId")) assertTrue(P0Mapping.patientCreate(local)[field].isJsonNull)
        }
    }

    /** 验证每个可写字段都能独立生成补丁，并支持显式清空。 */
    @Test fun eachWritableFieldIndependentlyProducesAnExplicitPatchIncludingClears() {
        val original = P0Mapping.patient(baseline())
        val edits = mapOf(
            "name" to original.copy(name = "更名"),
            "birthDate" to original.copy(birthDate = "2000-11-02"),
            "phoneNumber" to original.copy(phoneNumber = "+8613800000000"),
            "gender" to original.copy(gender = "FEMALE"),
            "birthYearMonth" to original.copy(birthYearMonth = "2000-11"),
            "attendingDoctorId" to original.copy(attendingDoctorId = "d"),
        )
        for ((field, edited) in edits) {
            val expectedKeys = if (field == "birthDate") setOf("birthDate", "birthYearMonth") else setOf(field)
            assertEquals(expectedKeys, P0Mapping.patientPatch(edited, baseline()).keySet())
            if (field != "name") {
                val populated = P0Mapping.patientCreate(edited)
                val clear = P0Mapping.patientPatch(original, populated)
                assertEquals(expectedKeys, clear.keySet())
                expectedKeys.forEach { assertTrue(clear[it].isJsonNull) }
            }
        }
    }

    /** 验证旧完整生日推导及空白电话规范化不会引发无意义补丁。 */
    @Test fun legacyFullBirthdayAndBlankPhoneNormalizationDoNotCausePatch() {
        val json = baseline().apply { addProperty("phoneNumber", "  "); addProperty("birthDate", "2000-11-02") }
        val local = P0Mapping.patient(json).toEntity().toDomain()
        assertEquals("2000-11", local.birthYearMonth)
        assertEquals(0, P0Mapping.patientPatch(local, json).size())
        assertEquals(0, P0Mapping.patientPatch(local.copy(birthYearMonth = null), json).size())
    }

    /** 验证医生摘要或服务端年龄变化不会被误判为患者编辑。 */
    @Test fun doctorSummaryAndServerAgeChangesNeverGeneratePatch() {
        val json = baseline(""", "attendingDoctorId":"d","age":25,"attendingDoctor":{"id":"d","displayName":"旧名","unavailable":false}""")
        val local = P0Mapping.patient(json).toEntity().toDomain()
        json.addProperty("age", 26)
        json["attendingDoctor"].asJsonObject.addProperty("displayName", "新名")
        assertEquals(0, P0Mapping.patientPatch(local, json).size())
        assertEquals("d", local.attendingDoctorId)
        assertNull(local.attendingDoctorName)
    }

    /** 验证修改出生月份清除旧完整生日，单独清除完整生日保留月份。 */
    @Test fun birthMonthEditClearsOldFullBirthdayAndFullDateClearRetainsMonth() {
        val json = baseline().apply {
            addProperty("birthDate", "2000-11-02"); addProperty("birthYearMonth", "2000-11")
        }
        val local = P0Mapping.patient(json)
        val changedMonth = P0Mapping.patientPatch(local.copy(birthDate = null, birthYearMonth = "2000-10"), json)
        assertEquals(setOf("birthDate", "birthYearMonth"), changedMonth.keySet())
        assertTrue(changedMonth["birthDate"].isJsonNull)
        assertEquals("2000-10", changedMonth["birthYearMonth"].asString)
        val dateOnlyClear = P0Mapping.patientPatch(local.copy(birthDate = null), json)
        assertEquals(setOf("birthDate"), dateOnlyClear.keySet())
        assertTrue(dateOnlyClear["birthDate"].isJsonNull)
    }
}
