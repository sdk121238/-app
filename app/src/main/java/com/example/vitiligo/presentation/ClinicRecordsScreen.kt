package com.example.vitiligo.presentation

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.data.local.ClinicRecordRow
import com.example.vitiligo.domain.model.AREA_CHANGE_ATTENTION_PERCENT
import com.example.vitiligo.domain.model.LesionAnnotation
import com.example.vitiligo.domain.model.Patient
import com.example.vitiligo.domain.model.PatientDetails
import com.example.vitiligo.domain.model.formatClinicArea
import com.example.vitiligo.domain.model.patientSystemNumber
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.ClinicCaptureKindPill
import com.example.vitiligo.presentation.components.ClinicStatusTone
import com.example.vitiligo.presentation.components.EmptyState
import com.example.vitiligo.presentation.components.Glyph
import com.example.vitiligo.presentation.components.PageHeading
import com.example.vitiligo.presentation.components.StatusPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private enum class RecordFilter(val label: String) { ALL("全部"), STANDARD("标准采集"), OTHER("非标准采集") }

/** 从当前账号档案查看已完成拍摄，进入指定记录后可查看对比及导出。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClinicRecordsScreen(
    patientId: String? = null,
    onBack: (() -> Unit)? = null,
    onOpen: (lesionId: String, captureId: String) -> Unit,
) {
    val app = LocalContext.current.applicationContext as VitiligoApplication
    val workspace = remember(app) { app.workspace }
    val snapshot by remember(workspace, patientId) {
        workspace.database.clinic().observeCaptureRecords(patientId)
            .map { rows -> rows to clinicRecordMeasurements(rows) }
            .flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(initialValue = null)
    val records = snapshot?.first
    val measurements = snapshot?.second.orEmpty()
    val patients by remember(workspace) { workspace.patients.observeAll() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val patientsById = remember(patients) { patients.associateBy { it.id } }
    val searchIndex by produceState<List<PatientListEntry>>(emptyList(), patients) {
        value = withContext(Dispatchers.Default) { patients.buildSearchIndex() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var groupByLesion by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(RecordFilter.ALL) }
    var previewCaptureId by rememberSaveable(patientId) { mutableStateOf<String?>(null) }
    val matches = remember(records, searchIndex, query, filter, measurements) {
        val term = query.trim()
        val normalized = normalizePatientQuery(term)
        val matchedPatientIds = searchIndex.filter { it.matches(term, normalized) }
            .mapTo(mutableSetOf()) { it.patient.id }
        records.orEmpty().filter { row ->
            val standard = row.captureId in measurements
            val typeMatches = filter == RecordFilter.ALL || standard == (filter == RecordFilter.STANDARD)
            typeMatches && (term.isEmpty() || row.patientId in matchedPatientIds || row.bodySite.contains(term, ignoreCase = true))
        }
    }
    val groups = remember(matches, groupByLesion) {
        // 使用病灶 ID 分组，避免同名患者的同部位记录被合并。
        matches.groupBy { if (groupByLesion) it.lesionId else doctorWorkbenchDate(it.capturedAt).toString() }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val name = patientId?.let { patientsById[it]?.name }
            val patient = patientId?.let(patientsById::get)
            val context = listOfNotNull(name ?: "门诊", patient?.hospitalChartNumber ?: patientId?.let(::patientSystemNumber), records?.let { "${it.size} 条记录" })
            PageHeading(if (patientId == null) "拍摄与随访记录" else "随访时间轴", context.joinToString(" · "), onBack)
        }
        item {
            val searchLabel = "搜索姓名、尾号或编号"
            OutlinedTextField(query, { query = it.take(128) }, label = { Text(searchLabel) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            RecordViewControls(groupByLesion, { groupByLesion = it }, filter, { filter = it })
        }
        when {
            records == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            matches.isEmpty() -> item {
                EmptyState(if (query.isBlank() && filter == RecordFilter.ALL) "暂无拍摄记录" else "没有匹配的记录",
                    if (filter == RecordFilter.ALL) "完成的拍摄可在这里查看。" else "可切换筛选，查看其他拍摄记录。")
            }
        }
        for ((group, rows) in groups) {
            item(key = "group:$group") {
                Text(if (groupByLesion) "${rows.first().patientName} · ${rows.first().lesionLabel()}" else group,
                    style = MaterialTheme.typography.titleMedium)
            }
            items(rows, key = { it.captureId }) { row ->
                val annotation = key(workspace, row.captureId, row.imagePath) {
                    produceState<LesionAnnotation?>(null, row) {
                        value = workspace.captures.get(row.captureId)?.takeIf { it.imagePath == row.imagePath }?.annotation
                    }.value
                }
                ClinicRecordCard(row, patientsById[row.patientId], measurements[row.captureId], annotation,
                    onPreview = { previewCaptureId = row.captureId },
                    onOpen = { onOpen(row.lesionId, row.captureId) })
            }
        }
    }
    val preview = previewCaptureId?.let { id -> records?.firstOrNull { it.captureId == id } }
    if (preview != null) ClinicRecordOriginal(preview.imagePath) { previewCaptureId = null }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordViewControls(
    groupByLesion: Boolean,
    onGroupingChanged: (Boolean) -> Unit,
    filter: RecordFilter,
    onFilterChanged: (RecordFilter) -> Unit,
) {
    var filterOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
            SegmentedButton(selected = !groupByLesion, onClick = { onGroupingChanged(false) },
                shape = SegmentedButtonDefaults.itemShape(0, 2), icon = {}) {
                Text("按时间")
            }
            SegmentedButton(selected = groupByLesion, onClick = { onGroupingChanged(true) },
                shape = SegmentedButtonDefaults.itemShape(1, 2), icon = {}) {
                Text("按病灶")
            }
        }
        Box {
            OutlinedButton(onClick = { filterOpen = true }, modifier = Modifier.semantics {
                contentDescription = "筛选，${filter.label}"
            }) { Text(if (filter == RecordFilter.ALL) "筛选" else filter.label) }
            DropdownMenu(expanded = filterOpen, onDismissRequest = { filterOpen = false }) {
                RecordFilter.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        modifier = Modifier.semantics { selected = filter == option },
                        trailingIcon = { if (filter == option) AppGlyph(Glyph.CHECK) },
                        onClick = {
                            onFilterChanged(option)
                            filterOpen = false
                        },
                    )
                }
            }
        }
    }
}

/** 每张卡片都明确患者、病灶编号和拍摄时间。 */
@Composable
private fun ClinicRecordCard(
    row: ClinicRecordRow,
    patient: Patient?,
    measurement: ClinicRecordMeasurement?,
    annotation: LesionAnnotation?,
    onPreview: () -> Unit,
    onOpen: () -> Unit,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row {
            key(row.imagePath) {
                ClinicRecordThumbnail(row.imagePath, annotation, Modifier.padding(start = 12.dp, top = 12.dp), onPreview)
            }
            Row(Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "查看记录", onClick = onOpen).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.patientName, style = MaterialTheme.typography.titleMedium)
                    patient?.hospitalChartNumber?.takeIf(String::isNotBlank)?.let {
                        Text("医院病历号 $it", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("系统编号 ${patientSystemNumber(row.patientId)}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PatientDetails.phoneLast4(patient?.phoneNumber)?.let {
                        Text("电话尾号 $it", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("${row.lesionLabel()} · ${doctorWorkbenchDateTime(row.capturedAt)}",
                        style = MaterialTheme.typography.bodyMedium)
                    if (measurement != null) {
                        Text("面积 ${formatClinicArea(measurement.areaMm2)}", style = MaterialTheme.typography.bodyMedium)
                        val change = measurement.changePercent?.let { "较上次标准测量 %+.1f%%".format(it) }
                            ?: "无历史基线，暂不计算变化"
                        Text(change, style = MaterialTheme.typography.bodySmall)
                        ClinicCaptureKindPill(standard = true)
                        if (measurement.needsAttention) {
                            val threshold = AREA_CHANGE_ATTENTION_PERCENT.toInt()
                            StatusPill("需复核 · 面积变化 ≥ $threshold%", ClinicStatusTone.WAITING)
                        }
                    } else {
                        val status = remember(row) { row.qualityWithoutStandardMeasurement() }
                        ClinicCaptureKindPill(standard = false, fallback = status.label)
                        if (row.referenceOnly != true && row.analysisValid == true) {
                            row.areaMm2?.takeIf { it.isFinite() && it > 0 }?.let {
                                Text("历史面积 ${formatClinicArea(it)} · 不纳入趋势", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    row.qualityNote?.takeIf(String::isNotBlank)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall)
                    }
                    clinicRecordConfirmationLabel(row.assessment)?.let { StatusPill(it, ClinicStatusTone.DONE) }
                }
                AppGlyph(Glyph.BACK, Modifier.rotate(180f))
            }
        }
    }
}

@Composable
private fun ClinicRecordThumbnail(path: String, annotation: LesionAnnotation?, modifier: Modifier, onOpen: () -> Unit) {
    val bitmap by produceState<Bitmap?>(null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 640) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    Box(modifier.size(68.dp).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant)
        .clickable(role = Role.Button, onClickLabel = "查看原图", onClick = onOpen)
        .semantics { contentDescription = "查看病灶原图" }, contentAlignment = Alignment.Center) {
        val photo = bitmap
        if (photo == null) {
            AppGlyph(Glyph.CAMERA)
        } else {
            val image = remember(photo) { photo.asImageBitmap() }
            val viewport = remember(image, annotation) { recordThumbnailViewport(image.width, image.height, annotation) }
            val outline = remember(viewport) {
                viewport.outline.firstOrNull()?.let { first ->
                    Path().apply {
                        moveTo(first.x, first.y)
                        viewport.outline.drop(1).forEach { lineTo(it.x, it.y) }
                        close()
                    }
                }
            }
            Canvas(Modifier.matchParentSize()) {
                val scale = size.width / viewport.side
                withTransform({
                    translate(-viewport.left * scale, -viewport.top * scale)
                    scale(scale, scale, pivot = Offset.Zero)
                }) {
                    drawImage(image)
                    outline?.let {
                        drawPath(it, Color.Black, style = Stroke(3.dp.toPx() / scale))
                        drawPath(it, Color.White, style = Stroke(1.5.dp.toPx() / scale))
                    }
                }
            }
        }
    }
}

@Composable
private fun ClinicRecordOriginal(path: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("病灶原图", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
                CapturePhoto(path, Modifier.fillMaxWidth().weight(1f), "病灶原图", maxDimension = 2048)
            }
        }
    }
}

/** 编号来源与病例和拍摄页一致。 */
private fun ClinicRecordRow.lesionLabel() =
    "${lesionOrdinal?.let { "病灶 $it" } ?: "病灶编号待确认"} · ${siteLabel()}"

private fun ClinicRecordRow.siteLabel() = bodySite.ifBlank { "未标注部位" }
