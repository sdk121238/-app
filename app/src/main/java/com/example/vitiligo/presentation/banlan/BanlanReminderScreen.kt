package com.example.vitiligo.presentation.banlan

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private enum class SpotReminderMode(val label: String) {
    INHERIT("跟随默认"), CUSTOM("单独设置"), PAUSED("暂停提醒"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BanlanReminderScreen(
    store: BanlanReminderStore,
    spotId: String? = null,
    spotName: String? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val settings by store.settings.collectAsStateWithLifecycle()
    val override = spotId?.let { settings.overrides[it] }
    val initialSchedule = override?.schedule ?: settings.defaultSchedule
    var defaultEnabled by rememberSaveable(spotId) { mutableStateOf(settings.defaultEnabled) }
    var spotMode by rememberSaveable(spotId) {
        mutableStateOf(when {
            override?.paused == true -> SpotReminderMode.PAUSED
            override?.schedule != null -> SpotReminderMode.CUSTOM
            else -> SpotReminderMode.INHERIT
        })
    }
    var hasCustomSchedule by rememberSaveable(spotId) { mutableStateOf(override?.schedule != null) }
    var frequency by rememberSaveable(spotId) { mutableStateOf(initialSchedule.frequency) }
    var minuteOfDay by rememberSaveable(spotId) {
        mutableStateOf(initialSchedule.time.hour * 60 + initialSchedule.time.minute)
    }
    var saved by rememberSaveable(spotId) { mutableStateOf(false) }
    var dateText by rememberSaveable(spotId) { mutableStateOf(override?.nextDate?.toString()) }
    val chosenDate = dateText?.let(LocalDate::parse)
    val time = LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        store.refresh()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { store.refresh() }

    val showSchedule = spotId == null || spotMode == SpotReminderMode.CUSTOM
    val wantsNotifications = if (spotId == null) defaultEnabled else when (spotMode) {
        SpotReminderMode.INHERIT -> settings.defaultEnabled
        SpotReminderMode.CUSTOM -> true
        SpotReminderMode.PAUSED -> false
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                AppGlyph(Glyph.BACK, Modifier.semantics { contentDescription = "返回" })
            }
            Text("提醒设置", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        }

        if (spotId == null) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = defaultEnabled, role = Role.Switch) {
                        defaultEnabled = it
                        saved = false
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("启用默认提醒", style = MaterialTheme.typography.titleMedium)
                Switch(checked = defaultEnabled, onCheckedChange = null)
            }
            Text("适用于跟随默认提醒的小斑点。")
        } else {
            if (!spotName.isNullOrBlank()) Text(spotName, style = MaterialTheme.typography.titleMedium)
            Text("下次回访日期", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = {
                    val today = LocalDate.now()
                    val suggested = (chosenDate ?: settings.dueDates()[spotId]
                        ?: today.plusDays(frequency.days)).coerceAtLeast(today)
                    DatePickerDialog(context, { _, year, month, day ->
                        dateText = LocalDate.of(year, month + 1, day).toString()
                        spotMode = SpotReminderMode.CUSTOM
                        hasCustomSchedule = true
                        saved = false
                    }, suggested.year, suggested.monthValue - 1, suggested.dayOfMonth).apply {
                        datePicker.minDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    }.show()
                }) { Text(chosenDate?.let { "${it.monthValue} 月 ${it.dayOfMonth} 日" } ?: "选择日期") }
                if (chosenDate != null) TextButton(onClick = { dateText = null; saved = false }) { Text("按频率安排") }
            }
            Column(Modifier.selectableGroup()) {
                SpotReminderMode.entries.forEach { mode ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = spotMode == mode, role = Role.RadioButton, onClick = {
                                if (mode == SpotReminderMode.CUSTOM) hasCustomSchedule = true
                                spotMode = mode
                                saved = false
                            }),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = spotMode == mode, onClick = null)
                        Text(mode.label)
                    }
                }
            }
            if (spotMode == SpotReminderMode.INHERIT) {
                Text(if (settings.defaultEnabled) {
                    "默认计划 ${settings.defaultSchedule.frequency.label} · ${settings.defaultSchedule.time}"
                } else {
                    "默认提醒已关闭。"
                })
            }
        }

        if (showSchedule) {
            Text("提醒频率", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.selectableGroup()) {
                BanlanReminderFrequency.entries.forEach { option ->
                    FilterChip(
                        selected = option == frequency,
                        onClick = {
                            frequency = option
                            saved = false
                        },
                        label = { Text(option.label) },
                    )
                }
            }
            Text("提醒时间", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = {
                TimePickerDialog(context, { _, hour, minute ->
                    minuteOfDay = hour * 60 + minute
                    saved = false
                }, time.hour, time.minute, true).show()
            }) { Text(time.toString()) }
            Text("系统可能在所选时间之后送达通知。", style = MaterialTheme.typography.bodySmall)
        }

        Button(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            onClick = {
                val schedule = BanlanReminderSchedule(frequency, time)
                val enabling = if (spotId == null) defaultEnabled && !settings.defaultEnabled
                    else spotMode == SpotReminderMode.CUSTOM && (override?.schedule == null || override.paused)
                if (spotId == null) {
                    store.saveDefault(defaultEnabled, schedule)
                } else {
                    val newOverride = when (spotMode) {
                        SpotReminderMode.INHERIT -> null
                        SpotReminderMode.CUSTOM -> BanlanReminderOverride(schedule, nextDate = chosenDate)
                        SpotReminderMode.PAUSED -> BanlanReminderOverride(schedule.takeIf { hasCustomSchedule }, paused = true, nextDate = chosenDate)
                    }
                    store.saveOverride(spotId, newOverride)
                    if (spotMode == SpotReminderMode.INHERIT) dateText = null
                }
                store.refresh()
                saved = true
                if (enabling && store.settings.value.notificationStatus == BanlanNotificationStatus.PERMISSION_REQUIRED) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
        ) { Text("保存提醒") }

        if (saved) {
            Text("提醒已保存", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (wantsNotifications && settings.notificationStatus != BanlanNotificationStatus.AVAILABLE) {
            val status = settings.notificationStatus
            val feedback = if (status == BanlanNotificationStatus.CHANNEL_BLOCKED) {
                "系统已关闭斑斓提醒频道。开启后可收到通知，应用内仍会显示提醒。"
            } else {
                "通知权限未开启。开启后可收到通知，应用内仍会显示提醒。"
            }
            Text(feedback, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            OutlinedButton(onClick = { openNotificationSettings(context, status) }) {
                Text("打开系统通知设置")
            }
        }
    }
}

private fun openNotificationSettings(context: Context, status: BanlanNotificationStatus) {
    val intent = if (status == BanlanNotificationStatus.CHANNEL_BLOCKED) {
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, BANLAN_REMINDER_CHANNEL)
    } else {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    }
    intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
