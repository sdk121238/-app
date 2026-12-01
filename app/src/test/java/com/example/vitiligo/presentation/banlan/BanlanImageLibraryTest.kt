package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** 图库筛选、本地日期与比较资格不依赖 Compose 或模拟器。 */
class BanlanImageLibraryTest {
    @Test fun groupsByLocalDayAndKeepsNewestFirst() {
        val first = measured("first", "2026-11-17T15:59:00Z")
        val next = measured("next", "2026-11-17T16:01:00Z")
        val groups = banlanFootprintDays(listOf(first, next), BanlanPhotoFilter.ALL, ZoneId.of("Asia/Shanghai"))
        assertEquals(listOf(LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 17)), groups.map { it.date })
        assertEquals("next", groups.first().records.single().id)
    }

    @Test fun appearanceAndMeasuredFiltersCannotMixOldUnverifiedResults() {
        val standard = measured("measured")
        val reference = standard.copy(id = "reference", referenceOnly = true)
        val legacy = standard.copy(id = "legacy", metadataJson = "{}")
        val all = listOf(standard, reference, legacy)
        val zone = ZoneId.of("UTC")
        assertEquals(listOf(standard), banlanFootprintDays(all, BanlanPhotoFilter.MEASURED, zone).flatMap { it.records })
        assertEquals(setOf("reference", "legacy"), banlanFootprintDays(all, BanlanPhotoFilter.APPEARANCE, zone).flatMap { it.records }.map { it.id }.toSet())
        assertTrue(banlanFootprintDays(listOf(reference), BanlanPhotoFilter.MEASURED, zone).isEmpty())
    }

    @Test fun comparisonExplainsAppearanceAndVersionDifferences() {
        val left = measured("left")
        val right = measured("right", "2026-11-19T01:00:00Z")
        assertTrue(banlanComparisonGuidance(left, right).contains("可比较平面大小"))
        assertTrue(banlanComparisonGuidance(left, right.copy(referenceOnly = true)).contains("外观记录"))
        assertTrue(banlanComparisonGuidance(left, right.copy(analysis = right.analysis!!.copy(algorithmVersion = "banlan-segment-v1/v2"))).contains("测量版本"))
        assertTrue(banlanComparisonGuidance(left, right.copy(lesionId = "other")).contains("同一个小斑点"))
        assertTrue(banlanComparisonGuidance(left, left).contains("不同的照片"))
    }

    @Test fun oldBodyTextAndPhotoLimitsRemainUsable() {
        assertEquals("其他 · 名额", banlanBodySite("名额"))
        assertEquals("后背", banlanBodySite("后背"))
        assertEquals("颈部", banlanBodySite("颈部"))
        assertEquals(1f, banlanPhotoAspect(0, 0))
        assertEquals(0.75f, banlanPhotoAspect(900, 1200))
        assertTrue(banlanPhotoAspect(100, 4000) >= 0.6f)
    }

    private fun measured(id: String, time: String = "2026-11-18T01:00:00Z") = CaptureRecord(
        id = id, lesionId = "spot", imagePath = "", capturedAt = Instant.parse(time).toEpochMilli(), deviceModel = "phone",
        source = "CAMERA_LIVE", referenceOnly = false,
        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 5.0, qualityScore = 1.0),
        analysis = AnalysisResult(areaMm2 = 200.0, colorDifference = 5.0, algorithmVersion = "banlan-segment-v1/v1"),
        metadataJson = """{"clinicCaptureKind":"STANDARD","banlanOriginalSource":"CAMERA_LIVE","liveQc":{"allChecksPassed":true},"boxAreaMm2":200,"banlanCaptureType":"MEASURED","calibrationVersion":"patch-v1"}""",
    )
}
