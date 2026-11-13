package com.example.vitiligo.domain.model

import java.time.Clock
import java.time.LocalDate
import java.time.Period
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

/** 患者表单校验与读取时的动态年龄计算；计算所得年龄不持久化、不参与同步。 */
object PatientDetails {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val defaultClock: Clock get() = Clock.system(zone)
    private val genders = setOf("MALE", "FEMALE", "OTHER", "UNKNOWN")

    /** 去除电话两端空白，将未填写的值统一为空值。 */
    fun normalizePhoneNumber(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

    fun phoneLast4(value: String?): String? =
        value?.filter { it in '0'..'9' }?.takeIf { it.length >= 4 }?.takeLast(4)

    fun birthYear(patient: Patient): Int? =
        patient.birthDate?.let { return parseDate(it)?.year } ?: parseMonth(patient.birthYearMonth)?.year

    /** 以字段名为键返回错误，便于调用方展示校验结果，同时保持领域层不依赖界面类型。
     * 医生身份及是否可用仍须通过服务端医生列表和写入校验确认。
     */
    fun validate(
        name: String,
        phoneNumber: String? = null,
        gender: String? = null,
        birthYearMonth: String? = null,
        attendingDoctorId: String? = null,
        birthDate: String? = null,
        clock: Clock = defaultClock,
    ): Map<String, String> = buildMap {
        val today = LocalDate.now(clock.withZone(zone))
        if (name.isBlank() || name.length > 128) put("name", "姓名不能为空且不能超过128个字符")
        val phone = normalizePhoneNumber(phoneNumber)
        if (phone != null && !phone.matches(Regex("\\+?[0-9]{7,15}"))) put("phoneNumber", "电话应为可选+号及7至15位数字")
        if (gender != null && gender !in genders) put("gender", "请选择有效的性别")
        val month = parseMonth(birthYearMonth)
        val date = parseDate(birthDate)
        if (birthYearMonth != null && (month == null || month > YearMonth.from(today))) put("birthYearMonth", "出生年月须为YYYY-MM且不能晚于当前年月")
        if (birthDate != null && (date == null || date > today)) put("birthDate", "出生日期须为YYYY-MM-DD且不能晚于今天")
        if (date != null && month != null && YearMonth.from(date) != month) put("birthYearMonth", "出生年月须与完整生日属于同一月份")
        if (attendingDoctorId != null && !isUuid(attendingDoctorId)) put("attendingDoctorId", "请选择有效的主治医生")
    }

    /** 按上海时区动态计算年龄：完整生日按周岁，仅出生年月按月份估算；非法或未来日期返回未知。 */
    fun ageYears(patient: Patient, clock: Clock = defaultClock): Int? {
        val today = LocalDate.now(clock.withZone(zone))
        // 优先使用完整生日；日期非法或晚于今天时返回未知，避免生成看似有效的年龄。
        if (patient.birthDate != null) {
            val date = parseDate(patient.birthDate) ?: return null
            return if (date > today) null else Period.between(date, today).years
        }
        val month = parseMonth(patient.birthYearMonth) ?: return null
        val current = YearMonth.from(today)
        if (month > current) return null
        return current.year - month.year - if (current.monthValue < month.monthValue) 1 else 0
    }

    /** 严格解析正年份的出生年月，格式或日期非法时返回空值。 */
    private fun parseMonth(value: String?): YearMonth? = value?.takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}")) }
        ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }?.takeIf { it.year >= 1 }

    /** 严格解析正年份的完整生日，格式或日期非法时返回空值。 */
    private fun parseDate(value: String?): LocalDate? = value?.takeIf { it.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")) }
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.takeIf { it.year >= 1 }

    /** 检查医生标识是否为规范 UUID，忽略字母大小写。 */
    private fun isUuid(value: String): Boolean = runCatching { UUID.fromString(value).toString().equals(value, ignoreCase = true) }.getOrDefault(false)
}
