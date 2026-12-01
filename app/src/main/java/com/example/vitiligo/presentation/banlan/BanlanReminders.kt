package com.example.vitiligo.presentation.banlan

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private const val ALARM_ACTION = "com.example.vitiligo.banlan.REMINDER_ALARM"
internal const val BANLAN_REMINDER_CHANNEL = "banlan_reminders"
private const val NOTIFICATION_ID = 1
private const val STATE_KEY = "reminder_settings"

internal enum class BanlanReminderFrequency(val days: Long, val label: String) {
    WEEKLY(7, "每周"),
    TWO_WEEKS(14, "每两周"),
    FOUR_WEEKS(28, "每四周"),
}

internal data class BanlanReminderSchedule(
    val frequency: BanlanReminderFrequency = BanlanReminderFrequency.WEEKLY,
    val time: LocalTime = LocalTime.of(20, 0),
)

internal data class BanlanReminderOverride(
    val schedule: BanlanReminderSchedule? = null,
    val paused: Boolean = false,
    val nextDate: LocalDate? = null,
)

internal enum class BanlanNotificationStatus {
    AVAILABLE, PERMISSION_REQUIRED, APP_BLOCKED, CHANNEL_BLOCKED,
}

internal data class BanlanReminderSettings(
    val defaultEnabled: Boolean = false,
    val defaultSchedule: BanlanReminderSchedule = BanlanReminderSchedule(),
    val overrides: Map<String, BanlanReminderOverride> = emptyMap(),
    internal val baselines: Map<String, Long> = emptyMap(),
    internal val dispatchedAt: Map<String, Long> = emptyMap(),
    val notificationStatus: BanlanNotificationStatus = BanlanNotificationStatus.AVAILABLE,
    internal val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun activeIds(): Set<String> = baselines.keys.filterTo(linkedSetOf()) { effectiveSchedule(it) != null }

    /** 按最近一次拍摄计算。收到通知后，首页仍可提示尚未补拍的小斑点。 */
    fun dueDates(): Map<String, LocalDate> = activeIds().associateWith { id ->
        overrides[id]?.nextDate ?: dueDate(baselines.getValue(id), checkNotNull(effectiveSchedule(id)))
    }

    fun summary(spotId: String): String? {
        if (overrides[spotId]?.paused == true) return "已暂停提醒"
        val schedule = effectiveSchedule(spotId) ?: return null
        return "${schedule.frequency.label} · ${schedule.time}"
    }

    internal fun effectiveSchedule(spotId: String): BanlanReminderSchedule? {
        val override = overrides[spotId]
        if (override?.paused == true) return null
        return override?.schedule ?: defaultSchedule.takeIf { defaultEnabled }
    }

    internal fun nextDispatches(): Map<String, Long> = activeIds().associateWith { id ->
        val schedule = checkNotNull(effectiveSchedule(id))
        val dispatched = dispatchedAt[id]
        val dispatchedDate = dispatched?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val chosen = overrides[id]?.nextDate
        val firstPending = chosen?.takeIf { dispatchedDate == null || dispatchedDate < it }
        val next = firstPending ?: dueDate(maxOf(baselines.getValue(id), dispatched ?: Long.MIN_VALUE), schedule)
        next.atTime(schedule.time).atZone(zone).toInstant().toEpochMilli()
    }

    private fun dueDate(anchor: Long, schedule: BanlanReminderSchedule): LocalDate =
        Instant.ofEpochMilli(anchor).atZone(zone).toLocalDate().plusDays(schedule.frequency.days)
}

internal class BanlanReminderStore(context: Context) {
    private val backend = backendFor(context.applicationContext)
    val settings: StateFlow<BanlanReminderSettings> = backend.settings

    fun pause(spotId: String) = backend.change { current ->
        val override = current.overrides[spotId] ?: BanlanReminderOverride()
        current.copy(overrides = current.overrides + (spotId to override.copy(paused = true)))
    }

    /** capturedAt 是最近拍摄的 Unix 毫秒值，无拍摄记录时使用创建时间。 */
    fun updateLastCapture(spotId: String, capturedAt: Long) = backend.change { current ->
        current.withBaselines(current.baselines + (spotId to capturedAt))
    }

    /** 同步完整且已加载的快照。移除已删除或归档的小斑点及其提醒。 */
    fun replaceLastCaptures(capturedAtBySpot: Map<String, Long>) = backend.change { current ->
        current.withBaselines(capturedAtBySpot.toMap())
    }

    fun refresh() = backend.refresh()

    internal fun saveDefault(enabled: Boolean, schedule: BanlanReminderSchedule) = backend.change {
        it.copy(defaultEnabled = enabled, defaultSchedule = schedule)
    }

    internal fun saveOverride(spotId: String, override: BanlanReminderOverride?) = backend.change {
        val overrides = if (override == null) it.overrides - spotId else it.overrides + (spotId to override)
        val newDate = override?.nextDate
        it.copy(overrides = overrides,
            dispatchedAt = if (newDate != null && newDate != it.overrides[spotId]?.nextDate) it.dispatchedAt - spotId else it.dispatchedAt)
    }

    internal fun dispatch() = backend.dispatch()
    internal fun rescheduleAfterSystemChange() = backend.refresh(force = true)

    private companion object {
        private var backend: BanlanReminderBackend? = null

        @Synchronized
        fun backendFor(context: Context): BanlanReminderBackend =
            backend ?: BanlanReminderBackend(context).also { backend = it }
    }
}

/** 选定日期当天或之后拍摄即完成回访，下一次按原有频率安排。 */
private fun BanlanReminderSettings.withBaselines(updated: Map<String, Long>): BanlanReminderSettings = copy(
    baselines = updated,
    overrides = overrides.filterKeys { it in updated }.mapValues { (id, override) ->
        val latest = updated.getValue(id)
        val reachedDate = override.nextDate?.let { Instant.ofEpochMilli(latest).atZone(zone).toLocalDate() >= it } == true
        if (reachedDate && latest > (baselines[id] ?: Long.MAX_VALUE)) override.copy(nextDate = null) else override
    },
    dispatchedAt = dispatchedAt.filterKeys { it in updated },
)

/** Manifest 注册的接收器也用于进程退出后接收显式闹钟 Intent。 */
class BanlanReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ALARM_ACTION -> BanlanReminderStore(context).dispatch()
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED -> BanlanReminderStore(context).rescheduleAfterSystemChange()
        }
    }
}

private class BanlanReminderBackend(private val context: Context) {
    private val preferences = context.getSharedPreferences("banlan_reminders", Context.MODE_PRIVATE)
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val state = MutableStateFlow(withRuntimeState(readSettings()))
    val settings = state.asStateFlow()

    // A single one-shot alarm is shared by all spots. An unchanged due time leaves it armed.
    private var armedFor: Long? = null

    @Synchronized
    fun change(transform: (BanlanReminderSettings) -> BanlanReminderSettings) {
        val changed = transform(state.value)
        if (changed == state.value) return
        writeSettings(changed)
        state.value = withRuntimeState(changed)
        armNext()
    }

    @Synchronized
    fun refresh(force: Boolean = false) {
        state.value = withRuntimeState(state.value)
        armNext(force = force)
    }

    @Synchronized
    fun dispatch() {
        val current = withRuntimeState(state.value)
        state.value = current
        val now = System.currentTimeMillis()
        val due = current.nextDispatches().filterValues { it <= now }.keys
        var retryAt = 0L
        if (due.isNotEmpty() && current.notificationStatus == BanlanNotificationStatus.AVAILABLE) {
            try {
                postNotification()
                val updated = current.copy(dispatchedAt = current.dispatchedAt + due.associateWith { now })
                writeSettings(updated)
                state.value = updated
            } catch (_: SecurityException) {
                state.value = withRuntimeState(current)
                retryAt = now + 60_000
            }
        }
        armNext(force = true, noEarlierThan = retryAt)
    }

    private fun armNext(force: Boolean = false, noEarlierThan: Long = 0L) {
        val current = state.value
        val dueAt = if (current.notificationStatus == BanlanNotificationStatus.AVAILABLE) {
            current.nextDispatches().values.minOrNull()
        } else null
        val intent = Intent(context, BanlanReminderReceiver::class.java).setAction(ALARM_ACTION)
        if (dueAt == null) {
            PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                ?.let {
                    alarms.cancel(it)
                    it.cancel()
                }
        } else if (force || armedFor != dueAt) {
            val operation = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            alarms.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                maxOf(dueAt, System.currentTimeMillis(), noEarlierThan),
                operation,
            )
        }
        armedFor = dueAt
    }

    private fun withRuntimeState(current: BanlanReminderSettings): BanlanReminderSettings {
        val optedIn = current.defaultEnabled || current.overrides.values.any { !it.paused && it.schedule != null }
        if (optedIn && notifications.getNotificationChannel(BANLAN_REMINDER_CHANNEL) == null) {
            notifications.createNotificationChannel(
                NotificationChannel(BANLAN_REMINDER_CHANNEL, "斑斓提醒", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val status = when {
            Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED ->
                BanlanNotificationStatus.PERMISSION_REQUIRED
            !notifications.areNotificationsEnabled() -> BanlanNotificationStatus.APP_BLOCKED
            notifications.getNotificationChannel(BANLAN_REMINDER_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE ->
                BanlanNotificationStatus.CHANNEL_BLOCKED
            else -> BanlanNotificationStatus.AVAILABLE
        }
        return current.copy(notificationStatus = status, zone = ZoneId.systemDefault())
    }

    private fun postNotification() {
        val builder = Notification.Builder(context, BANLAN_REMINDER_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("斑斓提醒")
            .setContentText("有空时，打开斑斓记录一下吧。")
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setAutoCancel(true)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            builder.setContentIntent(PendingIntent.getActivity(context, 0, launch, PendingIntent.FLAG_IMMUTABLE))
        }
        notifications.notify(NOTIFICATION_ID, builder.build())
    }

    private fun readSettings(): BanlanReminderSettings {
        val raw = preferences.getString(STATE_KEY, null) ?: return BanlanReminderSettings()
        val json = try {
            JSONObject(raw)
        } catch (_: JSONException) {
            return BanlanReminderSettings()
        }
        val overrides = json.optJSONObject("overrides") ?: JSONObject()
        return BanlanReminderSettings(
            defaultEnabled = json.optBoolean("defaultEnabled"),
            defaultSchedule = json.optJSONObject("defaultSchedule")?.toSchedule() ?: BanlanReminderSchedule(),
            overrides = overrides.keys().asSequence().mapNotNull { id ->
                val entry = overrides.optJSONObject(id) ?: return@mapNotNull null
                id to BanlanReminderOverride(
                    entry.optJSONObject("schedule")?.toSchedule(), entry.optBoolean("paused"),
                    runCatching { LocalDate.parse(entry.optString("nextDate")) }.getOrNull(),
                )
            }.toMap(),
            baselines = json.optJSONObject("baselines").readTimestamps(),
            dispatchedAt = json.optJSONObject("dispatchedAt").readTimestamps(),
        )
    }

    private fun writeSettings(settings: BanlanReminderSettings) {
        val overrides = JSONObject()
        settings.overrides.forEach { (id, override) ->
            overrides.put(id, JSONObject().put("paused", override.paused).put("schedule", override.schedule?.toJson())
                .put("nextDate", override.nextDate?.toString()))
        }
        val json = JSONObject()
            .put("defaultEnabled", settings.defaultEnabled)
            .put("defaultSchedule", settings.defaultSchedule.toJson())
            .put("overrides", overrides)
            .put("baselines", JSONObject(settings.baselines))
            .put("dispatchedAt", JSONObject(settings.dispatchedAt))
        preferences.edit().putString(STATE_KEY, json.toString()).apply()
    }
}

private fun BanlanReminderSchedule.toJson() =
    JSONObject().put("days", frequency.days).put("minuteOfDay", time.hour * 60 + time.minute)

private fun JSONObject.toSchedule(): BanlanReminderSchedule {
    val defaults = BanlanReminderSchedule()
    val days = optLong("days")
    val minuteOfDay = optInt("minuteOfDay", -1)
    return BanlanReminderSchedule(
        frequency = BanlanReminderFrequency.entries.firstOrNull { it.days == days } ?: defaults.frequency,
        time = if (minuteOfDay in 0 until 24 * 60) LocalTime.of(minuteOfDay / 60, minuteOfDay % 60) else defaults.time,
    )
}

private fun JSONObject?.readTimestamps(): Map<String, Long> {
    if (this == null) return emptyMap()
    return keys().asSequence().mapNotNull { id ->
        (opt(id) as? Number)?.let { id to it.toLong() }
    }.toMap()
}
