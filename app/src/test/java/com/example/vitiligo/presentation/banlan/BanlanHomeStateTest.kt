package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CLINIC_STICKER_ID
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BanlanHomeStateTest {
    @Test fun legacyBodySiteRetainsItsOriginalTextInOtherGroup() {
        assertEquals("其他 · 名额", banlanBodySite("名额"))
        assertEquals("其他 · 名额", banlanBodySite("其他 · 名额"))
        assertEquals("手背", banlanBodySite("手背"))
    }

    @Test fun firstAppearanceRecordDoesNotPromiseAQuantitativeComparison() {
        val record = photo("first", "a", "2026-11-17T01:00:00Z")
        assertEquals("放上小贴再拍一次，就能记录大小", banlanFirstGreeting(record))
    }

    @Test fun captureOpensLatestOwnedSpotAndFallsBackToNewestUnphotographedSpot() {
        val earlier = spot("a").copy(createdAt = 10)
        val newer = spot("b").copy(createdAt = 20)
        val history = listOf(
            photo("last-deleted", "gone", "2026-11-17T03:00:00Z"),
            photo("last-owned", "a", "2026-11-17T02:00:00Z"),
            photo("older", "b", "2026-11-17T01:00:00Z"),
        )
        assertEquals(earlier, banlanDefaultCaptureSpot(listOf(newer, earlier), history))
        assertEquals(newer, banlanDefaultCaptureSpot(listOf(earlier, newer), emptyList()))
        assertEquals(earlier, banlanDefaultCaptureSpot(listOf(earlier), emptyList()))
        assertNull(banlanDefaultCaptureSpot(emptyList(), history))
    }
    private val today = LocalDate.parse("2026-11-17")
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test fun emptyHomeIgnoresRecordsForRemovedSpots() {
        val state = home(emptyList(), photo("removed", "a", "2026-11-17T01:00:00Z"))

        assertEquals(BanlanHomeHighlight.Empty, state.highlight)
        assertEquals(emptyList<Lesion>(), state.quickSpots)
    }

    @Test fun todayUsesLocalMidnightAndTakesPriorityOverDueReminder() {
        val future = photo("future-clock", "a", "2026-11-17T16:00:00Z")
        val recent = photo("recent", "a", "2026-11-16T16:00:00Z")
        val old = photo("old", "b", "2026-11-12T10:00:00Z")
        val due = mapOf("b" to today)

        val local = home(listOf(spot("a"), spot("b")), future, recent, old, due = due, active = setOf("b"))
        assertEquals(recent, (local.highlight as BanlanHomeHighlight.Today).record)

        val utc = home(listOf(spot("a"), spot("b")), recent, old, due = due, active = setOf("b"), zone = ZoneOffset.UTC)
        assertEquals(old, (utc.highlight as BanlanHomeHighlight.Due).record)
    }

    @Test fun firstRecordIncludesAppearanceOnlyAndInactiveReminderDoesNotOverrideIt() {
        val first = photo("first", "a", "2026-11-15T10:00:00Z")
        val state = home(listOf(spot("a")), first, due = mapOf("a" to today.minusDays(1)))

        assertEquals(first, (state.highlight as BanlanHomeHighlight.First).record)
    }

    @Test fun dueHighlightUsesOldestLastCaptureAmongActiveRemindersDueTodayOrEarlier() {
        val scheduledLater = photo("later", "d", "2026-11-15T12:00:00Z")
        val recent = photo("recent", "a", "2026-11-15T10:00:00Z")
        val oldestActive = photo("old", "b", "2026-11-14T10:00:00Z")
        val inactive = photo("inactive", "c", "2026-11-10T10:00:00Z")
        val previous = photo("previous", "a", "2026-11-09T10:00:00Z")
        val state = home(
            listOf(spot("a"), spot("b"), spot("c"), spot("d")), scheduledLater, recent, oldestActive, inactive, previous,
            due = mapOf("a" to today.minusDays(1), "b" to today, "c" to today.minusDays(2), "d" to today.plusDays(1)),
            active = setOf("a", "b", "d"),
        )

        assertEquals(oldestActive, (state.highlight as BanlanHomeHighlight.Due).record)
    }

    @Test fun aNeverPhotographedSpotCanBeDueFromItsCreationDate() {
        val pending = spot("a").copy(createdAt = Instant.parse("2026-11-12T10:00:00Z").toEpochMilli())
        val newer = photo("newer", "b", "2026-11-14T10:00:00Z")
        val state = home(
            listOf(pending, spot("b")), newer,
            due = mapOf("a" to today, "b" to today), active = setOf("a", "b"),
        )

        val due = state.highlight as BanlanHomeHighlight.Due
        assertEquals(pending, due.spot)
        assertNull(due.record)
    }

    @Test fun regularHomeComparesTheLatestEligibleSameSpotPair() {
        val current = measured("current", "a", "2026-11-15T10:00:00Z", area = 80.0)
        val previous = measured("previous", "a", "2026-11-12T10:00:00Z", area = 100.0)
        val state = home(
            listOf(spot("a"), spot("b")),
            photo("newest-photo", "a", "2026-11-16T10:00:00Z"),
            measured("other-spot", "b", "2026-11-16T09:00:00Z", area = 45.0),
            current,
            measured("invalid", "a", "2026-11-14T10:00:00Z", area = Double.NaN),
            previous,
            measured("older", "a", "2026-11-11T10:00:00Z", area = 125.0),
            photo("other-photo", "b", "2026-11-10T10:00:00Z"),
        )

        val change = requireNotNull((state.highlight as BanlanHomeHighlight.Regular).change)
        assertEquals("a", change.spot.id)
        assertEquals(current, change.current)
        assertEquals(-20.0, change.percent, 0.0001)
    }

    @Test fun regularHomeHidesChangeWithoutTwoMeasurementsForTheSameSpot() {
        val state = home(
            listOf(spot("a"), spot("b")),
            measured("a-measured", "a", "2026-11-15T10:00:00Z", area = 20.0),
            measured("b-measured", "b", "2026-11-14T10:00:00Z", area = 30.0),
            measured("reference", "a", "2026-11-13T10:00:00Z", area = 15.0).copy(referenceOnly = true),
            photo("b-photo", "b", "2026-11-12T10:00:00Z"),
        )

        assertNull((state.highlight as BanlanHomeHighlight.Regular).change)
    }

    @Test fun regularHomeDoesNotSubstituteAnOlderPairWhenNewestProvenanceDiffers() {
        val newest = measured("newest", "a", "2026-11-15T10:00:00Z", area = 80.0)
        val previous = measured("previous", "a", "2026-11-14T10:00:00Z", area = 100.0)
        val older = measured("older", "a", "2026-11-13T10:00:00Z", area = 120.0)
        val differentAlgorithm = newest.copy(analysis = newest.analysis!!.copy(algorithmVersion = "banlan-segment-v1/v2"))
        val differentCalibration = newest.copy(metadataJson = newest.metadataJson.replace("patch-v1", "patch-v2"))

        for (incompatible in listOf(differentAlgorithm, differentCalibration)) {
            val state = home(listOf(spot("a")), incompatible, previous, older)
            assertNull((state.highlight as BanlanHomeHighlight.Regular).change)
        }
    }

    @Test fun quickSpotsShowAtMostFiveWithRecentlyPhotographedSpotsFirst() {
        val spots = ('a'..'f').map { spot(it.toString()) }
        val state = home(spots, photo("first", "f", "2026-11-15T10:00:00Z"))

        assertEquals(listOf("f", "a", "b", "c", "d"), state.quickSpots.map { it.id })
    }

    private fun home(
        spots: List<Lesion>,
        vararg records: CaptureRecord,
        due: Map<String, LocalDate> = emptyMap(),
        active: Set<String> = emptySet(),
        zone: ZoneId = this.zone,
    ) = resolveBanlanHome(spots, records.groupBy { it.lesionId }, due, active, today, zone)

    private fun spot(id: String) = Lesion(id, "owner", "手背", id, createdAt = 0L)

    private fun photo(id: String, spotId: String, time: String) = CaptureRecord(
        id, spotId, "$id.jpg", Instant.parse(time).toEpochMilli(),
        deviceModel = "test", referenceOnly = true,
        metadataJson = """{"banlanCaptureType":"APPEARANCE_ONLY"}""",
    )

    private fun measured(id: String, spotId: String, time: String, area: Double) = photo(id, spotId, time).copy(
        calibration = CalibrationInfo(CLINIC_STICKER_ID, 20.0, 2.0, qualityScore = 1.0),
        analysis = AnalysisResult(areaMm2 = area, algorithmVersion = "banlan-segment-v1/v1"),
        source = "CAMERA_LIVE",
        referenceOnly = false,
        metadataJson = """{"banlanCaptureType":"MEASURED","clinicCaptureKind":"STANDARD","banlanOriginalSource":"CAMERA_LIVE","liveQc":{"allChecksPassed":true},"boxAreaMm2":200,"calibrationVersion":"patch-v1"}""",
    )
}

