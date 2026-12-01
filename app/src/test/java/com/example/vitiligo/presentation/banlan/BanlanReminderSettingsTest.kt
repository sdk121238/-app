package com.example.vitiligo.presentation.banlan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

class BanlanReminderSettingsTest {
    private val weekly = BanlanReminderSchedule(BanlanReminderFrequency.WEEKLY, LocalTime.of(20, 0))
    private val baseline = millis("2026-11-01T22:00:00Z")
    private val settings = BanlanReminderSettings(
        baselines = mapOf("inherited" to baseline, "custom" to baseline, "paused" to baseline),
        zone = ZoneOffset.UTC,
    )

    @Test
    fun schedulesRequireOptInAndHonorSpotOverridesAndPauses() {
        assertEquals(emptySet<String>(), settings.activeIds())
        val enabled = settings.copy(
            defaultEnabled = true,
            defaultSchedule = weekly,
            overrides = mapOf(
                "custom" to BanlanReminderOverride(schedule = weekly.copy(frequency = BanlanReminderFrequency.FOUR_WEEKS)),
                "paused" to BanlanReminderOverride(paused = true),
            ),
        )
        assertEquals(
            mapOf("inherited" to LocalDate.parse("2026-11-08"), "custom" to LocalDate.parse("2026-11-29")),
            enabled.dueDates(),
        )
        assertEquals(setOf("custom"), enabled.copy(defaultEnabled = false).activeIds())
        assertNull(enabled.copy(defaultEnabled = false).summary("inherited"))
    }

    @Test
    fun dispatchAdvancesItsOwnScheduleWhileHomeStillShowsOverdueCapture() {
        val enabled = settings.copy(
            defaultEnabled = true,
            defaultSchedule = weekly,
            dispatchedAt = mapOf("inherited" to millis("2026-11-10T21:00:00Z")),
        )
        assertEquals(LocalDate.parse("2026-11-08"), enabled.dueDates()["inherited"])
        assertEquals(millis("2026-11-17T20:00:00Z"), enabled.nextDispatches()["inherited"])
        assertEquals(millis("2026-11-08T20:00:00Z"), enabled.nextDispatches()["custom"])

        val capturedAgain = enabled.copy(baselines = mapOf("inherited" to millis("2026-11-12T08:00:00Z")))
        assertEquals(millis("2026-11-19T20:00:00Z"), capturedAgain.nextDispatches()["inherited"])
    }

    @Test
    fun aChosenNextDateShowsOnHomeAndTheFirstAlarmUsesIt() {
        val chosen = LocalDate.parse("2026-11-12")
        val planned = settings.copy(overrides = mapOf("custom" to BanlanReminderOverride(weekly, nextDate = chosen)))
        assertEquals(chosen, planned.dueDates()["custom"])
        assertEquals(millis("2026-11-12T20:00:00Z"), planned.nextDispatches()["custom"])
        val delivered = planned.copy(dispatchedAt = mapOf("custom" to millis("2026-11-12T20:05:00Z")))
        assertEquals(chosen, delivered.dueDates()["custom"])
        assertEquals(millis("2026-11-19T20:00:00Z"), delivered.nextDispatches()["custom"])
        val changedTime = delivered.copy(overrides = mapOf(
            "custom" to BanlanReminderOverride(weekly.copy(time = LocalTime.of(21, 0)), nextDate = chosen),
        ))
        assertEquals(millis("2026-11-19T21:00:00Z"), changedTime.nextDispatches()["custom"])
    }

    @Test
    fun timezoneChangesRecomputeLocalDateAndDstGapShiftsTheTrigger() {
        val enabled = settings.copy(defaultEnabled = true, defaultSchedule = weekly)
        val shanghai = enabled.copy(zone = ZoneId.of("Asia/Shanghai"))
        assertEquals(LocalDate.parse("2026-11-09"), shanghai.dueDates()["inherited"])
        assertEquals(millis("2026-11-09T12:00:00Z"), shanghai.nextDispatches()["inherited"])

        val dst = enabled.copy(
            baselines = mapOf("spot" to millis("2026-03-01T12:00:00Z")),
            defaultSchedule = weekly.copy(time = LocalTime.of(2, 30)),
            zone = ZoneId.of("America/New_York"),
        )
        assertEquals(millis("2026-03-08T07:30:00Z"), dst.nextDispatches()["spot"])
    }

    private fun millis(iso: String) = Instant.parse(iso).toEpochMilli()
}
