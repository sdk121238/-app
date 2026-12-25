package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import java.time.LocalDate
import java.time.ZoneId

internal data class BanlanHomeState(
    val highlight: BanlanHomeHighlight,
    val quickSpots: List<Lesion>,
)

internal sealed interface BanlanHomeHighlight {
    data object Empty : BanlanHomeHighlight
    data class Regular(val change: BanlanHomeChange?) : BanlanHomeHighlight

    sealed interface FeaturedSpot : BanlanHomeHighlight {
        val spot: Lesion
        val record: CaptureRecord?
    }

    data class First(override val spot: Lesion, override val record: CaptureRecord) : FeaturedSpot
    data class Due(override val spot: Lesion, override val record: CaptureRecord?) : FeaturedSpot
    data class Today(override val spot: Lesion, override val record: CaptureRecord) : FeaturedSpot
}

internal data class BanlanHomeChange(
    val spot: Lesion,
    val current: CaptureRecord,
    val percent: Double,
)

/** Each list in recordsBySpot is supplied newest first. Due dates already use the user's timezone. */
internal fun resolveBanlanHome(
    spots: List<Lesion>,
    recordsBySpot: Map<String, List<CaptureRecord>>,
    reminderDueDates: Map<String, LocalDate>,
    activeReminderIds: Set<String>,
    today: LocalDate,
    zone: ZoneId,
): BanlanHomeState {
    if (spots.isEmpty()) return BanlanHomeState(BanlanHomeHighlight.Empty, emptyList())

    val startOfToday = today.atStartOfDay(zone).toInstant().toEpochMilli()
    val startOfTomorrow = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val todayHighlight = spots.asSequence().mapNotNull { spot ->
        recordsBySpot[spot.id]?.firstOrNull { it.capturedAt < startOfTomorrow }
            ?.takeIf { it.capturedAt >= startOfToday }?.let { BanlanHomeHighlight.Today(spot, it) }
    }.maxByOrNull { it.record.capturedAt }
    val highlight = todayHighlight ?: resolveBanlanPastHighlight(spots, recordsBySpot, reminderDueDates, activeReminderIds, today)
    val quickSpots = spots.sortedByDescending { recordsBySpot[it.id]?.firstOrNull()?.capturedAt }.take(5)
    return BanlanHomeState(highlight, quickSpots)
}

private fun resolveBanlanPastHighlight(
    spots: List<Lesion>,
    recordsBySpot: Map<String, List<CaptureRecord>>,
    reminderDueDates: Map<String, LocalDate>,
    activeReminderIds: Set<String>,
    today: LocalDate,
): BanlanHomeHighlight {
    val dueSpot = spots.asSequence().filter { spot ->
        spot.id in activeReminderIds && reminderDueDates[spot.id]?.let { it <= today } == true
    }.minByOrNull { recordsBySpot[it.id]?.firstOrNull()?.capturedAt ?: it.createdAt }
    if (dueSpot != null) {
        return BanlanHomeHighlight.Due(dueSpot, recordsBySpot[dueSpot.id]?.firstOrNull())
    }

    val firstHighlight = spots.asSequence().mapNotNull { spot ->
        recordsBySpot[spot.id]?.singleOrNull()?.let { BanlanHomeHighlight.First(spot, it) }
    }.maxByOrNull { it.record.capturedAt }
    if (firstHighlight != null) return firstHighlight

    return BanlanHomeHighlight.Regular(spots.asSequence().mapNotNull { spot ->
        recentBanlanChange(spot, recordsBySpot[spot.id].orEmpty())
    }.maxByOrNull { it.current.capturedAt })
}

private fun recentBanlanChange(spot: Lesion, records: List<CaptureRecord>): BanlanHomeChange? {
    val pair = records.asSequence().filter { it.isBanlanMeasured() }.take(2).toList()
    if (pair.size < 2) return null
    val (current, previous) = pair
    val change = banlanMeasurementChange(previous, current) ?: return null
    val previousAreaCm2 = checkNotNull(previous.analysis?.areaMm2) / 100.0
    val percent = change.areaCm2 / previousAreaCm2 * 100.0
    return percent.takeIf(Double::isFinite)?.let { BanlanHomeChange(spot, current, it) }
}


/** 只承诺上一张记录实际具备的比较能力。 */
internal const val BANLAN_FIRST_MEASUREMENT_HINT = "放上小贴再拍一次，就能记录大小"

internal fun banlanFirstGreeting(record: CaptureRecord): String =
    if (record.hasSpectrum) "第一组光谱已收进足迹"
    else if (record.isBanlanMeasured()) "已记录大小，下次可以再拍一张"
    else BANLAN_FIRST_MEASUREMENT_HINT

/** 忽略已移除的小斑点。没有拍过时，默认打开最近建立的小斑点。 */
internal fun banlanDefaultCaptureSpot(spots: List<Lesion>, records: List<CaptureRecord>): Lesion? {
    val byId = spots.associateBy { it.id }
    val recent = records.asSequence().filter { it.lesionId in byId }.maxByOrNull { it.capturedAt }
    return recent?.let { byId[it.lesionId] } ?: spots.maxByOrNull { it.createdAt }
}

/** 旧部位保留原文字，以“其他”分组；重复运行不叠加前缀。 */
internal fun banlanBodySite(raw: String): String {
    val site = raw.trim()
    return when {
        site in setOf("手背", "前臂", "面部", "颈部", "躯干", "后背", "后脑", "手掌", "腿部", "其他") -> site
        site.startsWith("其他 · ") -> site
        site.isBlank() -> "其他"
        else -> "其他 · $site"
    }
}
