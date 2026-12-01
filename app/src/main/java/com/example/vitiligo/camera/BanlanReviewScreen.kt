package com.example.vitiligo.camera

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.vitiligo.VitiligoApplication
import com.example.vitiligo.presentation.banlan.BanlanCareSuggestion
import com.example.vitiligo.algorithms.AlgorithmModules
import com.example.vitiligo.algorithms.SegmentationRequest
import com.example.vitiligo.algorithms.ContourGeometry
import com.example.vitiligo.algorithms.rgbToLab
import com.example.vitiligo.algorithms.stickerExclusion
import com.example.vitiligo.data.local.CaptureDraftEntity
import com.example.vitiligo.data.local.V1_STICKER_MARKER_ID
import com.example.vitiligo.data.local.isVerifiedV1Sticker
import com.example.vitiligo.domain.model.AnalysisResult
import com.example.vitiligo.domain.model.CalibrationInfo
import com.example.vitiligo.domain.model.ImagePoint
import com.example.vitiligo.domain.model.LesionAnnotation
import java.io.IOException
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BOX_STEP = 0
private const val REFERENCE_STEP = 1
private const val SAVE_STEP = 2
private const val SAVE_ERROR = "没有保存成功，已经帮你暂存，稍后再试"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BanlanReviewScreen(
    draft: CaptureDraftEntity,
    openCvReady: Boolean,
    working: Boolean,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    onEditorState: (String) -> Unit,
    onSaveAppearance: (String?, BanlanAppearanceReason) -> Unit,
    onSaveMeasurement: (CalibrationInfo, AnalysisResult, LesionAnnotation, String?) -> Unit,
) {
    val algorithms = (LocalContext.current.applicationContext as VitiligoApplication).algorithms
    val gallery = draft.deviceModel.startsWith("相册导入")
    val liveGate = remember(draft.deviceModel, draft.referenceOnly, draft.editorState) {
        draft.hasBanlanLiveMarkerGate()
    }
    val initial = remember(draft.captureId) {
        EditorDraftSnapshot.decode(draft.editorState)?.takeIf { it.mode.startsWith("banlan-review:") }
            ?: EditorDraftSnapshot(doctorLiveMarkerGatePassed = liveGate)
    }
    var encoded by rememberSaveable(draft.captureId) { mutableStateOf(initial.encode()) }
    val editor = remember(encoded) { EditorDraftSnapshot.decode(encoded) ?: initial }
    val tags = banlanReviewTags(editor.mode)
    val chosenAppearance = editor.mode.startsWith("banlan-review:photo:")
    var retry by remember(draft.captureId) { mutableIntStateOf(0) }
    var message by remember(draft.captureId) { mutableStateOf<String?>(null) }
    val photo = key(draft.captureId, retry) { rememberCapturePhoto(draft.imagePath) }
    val image = photo.bitmap

    var inspection by remember(image, gallery, openCvReady) { mutableStateOf<BanlanInspection?>(null) }
    LaunchedEffect(image, gallery, openCvReady) {
        if (image != null && !gallery && openCvReady) {
            inspection = withContext(Dispatchers.Default) { inspectBanlanPhoto(image, algorithms) }
        }
    }
    val verified = (inspection as? BanlanInspection.Verified)
        ?.takeIf { liveGate && openCvReady }
    val checkingPhoto = image != null && !gallery && openCvReady && inspection == null
    val step = if (verified == null || chosenAppearance) SAVE_STEP else editor.step
    val sticker = verified?.sticker.orEmpty()
    val roi = remember(image, editor.points) {
        image?.let { BanlanRoi.restore(editor.points, it.width, it.height) }
    }
    val shouldSuggest = image != null && verified != null && step == BOX_STEP && roi == null
    var automaticRoi by remember(image, verified) { mutableStateOf<BanlanRoi?>(null) }
    var suggestionFinished by remember(image, verified) { mutableStateOf(false) }
    LaunchedEffect(image, verified, shouldSuggest) {
        if (shouldSuggest && !suggestionFinished) {
            automaticRoi = withContext(Dispatchers.Default) { suggestBanlanRoi(image, verified, algorithms) }
            suggestionFinished = true
        }
    }
    val findingRoi = shouldSuggest && !suggestionFinished
    val fallbackRoi = remember(image, verified) { image?.let { defaultBanlanRoi(it.width, it.height, sticker) } }
    val box = roi ?: automaticRoi ?: fallbackRoi.takeUnless { findingRoi }
    val reference = editor.reference?.takeIf {
        image != null && roi != null && banlanReferenceIsValid(it, roi, sticker, image.width, image.height)
    }

    val needsAnalysis = step == SAVE_STEP && !chosenAppearance && verified != null
    var outcome by remember(image, verified, roi, reference, needsAnalysis, editor.confirmed) {
        mutableStateOf<BanlanMeasurement?>(null)
    }
    LaunchedEffect(image, verified, roi, reference, needsAnalysis, editor.confirmed) {
        if (needsAnalysis && image != null && verified != null) {
            outcome = if (editor.confirmed && roi != null) {
                withContext(Dispatchers.Default) { measureBanlanRoi(image, roi, reference, verified, algorithms) }
            } else BanlanMeasurement.Appearance
        }
    }
    val captureReason = ReferenceCaptureReason.fromQualityNote(draft.qualityNote)
    val appearanceReason = when {
        gallery -> BanlanAppearanceReason.ALBUM
        inspection is BanlanInspection.PoorDetail -> (inspection as BanlanInspection.PoorDetail).reason
        inspection == BanlanInspection.NoSticker -> BanlanAppearanceReason.STICKER
        captureReason == ReferenceCaptureReason.CANNOT_ALIGN -> BanlanAppearanceReason.ALIGNMENT
        chosenAppearance || captureReason == ReferenceCaptureReason.APPEARANCE_CHOSEN -> BanlanAppearanceReason.CHOSEN
        !openCvReady -> BanlanAppearanceReason.UNAVAILABLE
        !liveGate -> BanlanAppearanceReason.LIVE_CHECKS
        else -> BanlanAppearanceReason.RANGE
    }

    fun publish(state: EditorDraftSnapshot): Boolean {
        val update = state.copy(doctorLiveMarkerGatePassed = liveGate).encode()
        encoded = update
        return try {
            onEditorState(update)
            true
        } catch (_: IOException) {
            message = SAVE_ERROR
            false
        }
    }
    fun update(state: EditorDraftSnapshot, nextTags: Set<BanlanReviewTag> = tags, appearance: Boolean = chosenAppearance) {
        message = null
        publish(state.copy(mode = banlanReviewMode(appearance, nextTags)))
    }
    fun goBack() {
        if (working) return
        when {
            verified == null || step == BOX_STEP -> if (publish(editor)) onBack()
            step == REFERENCE_STEP -> update(editor.copy(step = BOX_STEP, confirmed = false))
            else -> update(
                editor.copy(step = if (editor.confirmed) REFERENCE_STEP else BOX_STEP),
                appearance = false,
            )
        }
    }
    fun finish() {
        if (working || image == null || checkingPhoto || step != SAVE_STEP || (needsAnalysis && outcome == null)) return
        val current = checkNotNull(EditorDraftSnapshot.decode(encoded))
        val selectedTags = banlanReviewTags(current.mode)
        val saving = current.copy(mode = banlanReviewMode(chosenAppearance, selectedTags))
        if (!publish(saving)) return
        message = null
        val measurement = outcome as? BanlanMeasurement.Valid
        try {
            if (needsAnalysis && verified != null && measurement != null && roi != null) {
                val annotation = LesionAnnotation(measurement.points, image.width, image.height, measurement.segmentVersion, editor.edited)
                onSaveMeasurement(verified.calibration, measurement.analysis, annotation, selectedTags.takeIf { it.isNotEmpty() }?.joinToString("、") { it.label })
            } else {
                onSaveAppearance(selectedTags.takeIf { it.isNotEmpty() }?.joinToString("、") { it.label }, appearanceReason)
            }
        } catch (_: IOException) {
            message = SAVE_ERROR
        }
    }

    BackHandler { goBack() }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !working, onClick = ::goBack) { Text("返回") }
            Text(
                "拍拍",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
            if (!gallery) TextButton(enabled = !working, onClick = {
                if (publish(editor)) onRetake()
            }) { Text("重拍") }
        }

        if (image == null) {
            if (photo.finished) {
                Text("暂时打不开这张照片，草稿还在")
                TextButton(enabled = !working, onClick = { retry++ }) { Text("重试") }
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            return@Column
        }
        val showBox = verified != null && !chosenAppearance
        val changeBox: ((BanlanRoi) -> Unit)? = if (!working && showBox && step == BOX_STEP && !findingRoi) {
            { next -> update(editor.copy(points = next.points, edited = true, confirmed = false)) }
        } else null
        val chooseReference: ((ImagePoint) -> Unit)? = if (!working && showBox && step == REFERENCE_STEP && roi != null) {
            { point ->
                val pixel = ImagePoint(point.x.toInt().toFloat(), point.y.toInt().toFloat())
                if (banlanReferenceIsValid(point, roi, sticker, image.width, image.height)) {
                    update(editor.copy(reference = pixel))
                } else {
                    message = "请点选框外、避开小贴的一处正常皮肤"
                }
            }
        } else null
        BanlanPhotoCanvas(
            image, Modifier.fillMaxWidth().weight(1f), box.takeIf { showBox },
            reference.takeIf { showBox && step != BOX_STEP }, changeBox, chooseReference, (outcome as? BanlanMeasurement.Valid)?.points.orEmpty(),
        )

        when {
            checkingPhoto -> {
                Text("正在认小贴")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            step == BOX_STEP -> {
                Text("框选范围", style = MaterialTheme.typography.titleMedium)
                Text(when {
                    findingRoi -> "正在寻找小斑点"
                    roi != null -> "拖动框或四角，圈住小斑点"
                    automaticRoi != null -> "已建议范围，请确认是否完整圈住小斑点"
                    else -> "没找到明确的范围，请拖动框或四角圈住小斑点"
                })
                Button(enabled = !working && !findingRoi, onClick = {
                    when {
                        box == null || !box.hasDetailPixels -> message = "请框住完整的范围"
                        box.intersects(sticker) -> message = "把小贴留在框选范围外"
                        else -> update(editor.copy(points = box.points, step = REFERENCE_STEP, confirmed = true))
                    }
                }) { Text("就是这里") }
                TextButton(enabled = !working, onClick = {
                    update(editor.copy(step = SAVE_STEP), appearance = true)
                }) { Text("只记录外观") }
            }
            step == REFERENCE_STEP -> {
                Text("选一处正常皮肤（可跳过）", style = MaterialTheme.typography.titleMedium)
                Text("在这张照片里轻点框外的一处正常皮肤，避开小贴")
                Button(
                    enabled = !working,
                    onClick = { update(editor.copy(step = SAVE_STEP)) },
                ) { Text(if (reference == null) "只测量大小" else "下一步") }
                TextButton(enabled = !working, onClick = {
                    update(editor.copy(step = SAVE_STEP), appearance = true)
                }) { Text("只记录外观") }
            }
            else -> {
                val status = when {
                    gallery || chosenAppearance || verified == null -> appearanceReason.guidance
                    outcome is BanlanMeasurement.Rejected -> (outcome as BanlanMeasurement.Rejected).reason
                    outcome == BanlanMeasurement.Appearance -> "测量误差较大，建议重拍。请框住完整范围并留一点边缘。"
                    outcome is BanlanMeasurement.Valid -> "白线圈出这次测量的范围，可返回调整框选。"
                    else -> "正在计算大小和颜色差"
                }
                status?.let { Text(it) }
                if (needsAnalysis && outcome == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                for (feeling in listOf(false, true)) {
                    Text(if (feeling) "我的感受（可选）" else "生活记录（可选）", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BanlanReviewTag.entries.filter { it.feeling == feeling }.forEach { option ->
                            FilterChip(
                                selected = option in tags, enabled = !working,
                                onClick = {
                                    val current = checkNotNull(EditorDraftSnapshot.decode(encoded))
                                    val selected = banlanReviewTags(current.mode)
                                    update(current, nextTags = if (option in selected) selected - option else selected + option)
                                },
                                label = { Text(option.label) },
                            )
                        }
                    }
                }
                if (tags.any { it.feeling }) BanlanCareSuggestion()
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !working && image != null && !checkingPhoto && (!needsAnalysis || outcome != null),
                    onClick = ::finish,
                ) { Text("完成") }
            }
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

internal sealed interface BanlanInspection {
    data object NoSticker : BanlanInspection
    data class PoorDetail(val reason: BanlanAppearanceReason) : BanlanInspection
    data class Verified(val calibration: CalibrationInfo, val sticker: List<ImagePoint>) : BanlanInspection
}

internal fun inspectBanlanPhoto(image: Bitmap, algorithms: AlgorithmModules): BanlanInspection {
    return try {
        val quality = algorithms.quality.inspect(image)
        banlanPhotoQualityIssue(quality)?.let { return BanlanInspection.PoorDetail(it) }
        val marker = algorithms.sticker.inspect(image)
        val scale = marker.pixelsPerMm ?: return BanlanInspection.NoSticker
        if (!marker.detected) return BanlanInspection.NoSticker
        val calibration = CalibrationInfo(
            V1_STICKER_MARKER_ID, MarkerDetectionResult.MARKER_EDGE_MM, scale,
            marker.swatchRgb.map(::rgbToLab), quality.score, marker.swatchRgb, marker.colorCorrection,
        )
        if (!calibration.isVerifiedV1Sticker()) return BanlanInspection.NoSticker
        val sticker = stickerExclusion(marker.corners.map { ImagePoint(it.x, it.y) })
        if (sticker.size != 4 || sticker.any { !it.x.isFinite() || !it.y.isFinite() }) {
            return BanlanInspection.NoSticker
        }
        BanlanInspection.Verified(calibration, sticker)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        BanlanInspection.NoSticker
    } catch (_: OutOfMemoryError) {
        BanlanInspection.NoSticker
    }
}

internal sealed interface BanlanMeasurement {
    data object Appearance : BanlanMeasurement
    data class Rejected(val reason: String, val diagnostic: String? = null) : BanlanMeasurement
    data class Valid(val analysis: AnalysisResult, val points: List<ImagePoint>, val segmentVersion: String) : BanlanMeasurement
}

/** 框选是搜索范围。只有识别出框内完整且可重复的边界，才输出平面估算值。 */
internal suspend fun measureBanlanRoi(
    image: Bitmap,
    roi: BanlanRoi,
    reference: ImagePoint?,
    verified: BanlanInspection.Verified,
    algorithms: AlgorithmModules,
): BanlanMeasurement {
    if (!roi.hasDetailPixels || roi.intersects(verified.sticker)) return BanlanMeasurement.Appearance
    if (reference != null && !banlanReferenceIsValid(reference, roi, verified.sticker, image.width, image.height)) {
        return BanlanMeasurement.Appearance
    }
    return try {
        val left = ceil(roi.left).toInt()
        val top = ceil(roi.top).toInt()
        val detail = Bitmap.createBitmap(image, left, top, roi.pixelWidth, roi.pixelHeight)
        val calibration = verified.calibration
        val attempts = try {
            val quality = algorithms.quality.inspect(detail)
            if (!BanlanCaptureSettings.passesStillQuality(quality)) {
                return BanlanMeasurement.Rejected("框内太暗、太亮或不够清晰。调整光线并对焦后重拍。")
            }
            val seed = ImagePoint(detail.width / 2f, detail.height / 2f)
            BanlanCaptureSettings.segmentationTolerances.map { tolerance ->
                val segment = algorithms.segmentation.segment(SegmentationRequest(detail, seed, tolerance = tolerance, smoothTexture = true))
                val margin = BanlanCaptureSettings.contourMarginPx
                if (!segment.success) return BanlanMeasurement.Rejected("没找到完整边界，请调整框选，让目标居中并留一点边缘。", segment.message)
                if (!ContourGeometry.isValid(segment.points) || segment.points.any {
                        it.x <= margin || it.y <= margin ||
                            it.x >= detail.width - 1 - margin || it.y >= detail.height - 1 - margin
                    }) return BanlanMeasurement.Rejected("边界碰到框边或不完整，请把整片区域框住。")
                val points = segment.points.map { ImagePoint(it.x + left, it.y + top) }
                val result = algorithms.measurement.analyze(image, points, reference ?: points.first(), calibration)
                val maxArea = roi.areaPx / (calibration.pixelsPerMm * calibration.pixelsPerMm)
                if (!result.fitsBanlanRoi(maxArea)) return BanlanMeasurement.Rejected("没能计算有效的平面大小，请调整框选。")
                BanlanMeasurement.Valid(result, points, segment.version)
            }
        } finally {
            if (detail !== image) detail.recycle()
        }
        val areas = attempts.map { checkNotNull(it.analysis.areaMm2) }
        val variation = (areas.max() - areas.min()) / areas.average()
        if (!variation.isFinite() || variation > BanlanCaptureSettings.maxSegmentationVariation) {
            return BanlanMeasurement.Rejected("测量误差较大，建议重拍。")
        }
        val measured = attempts[1]
        measured.copy(analysis = measured.analysis.copy(
            colorDifference = measured.analysis.colorDifference.takeIf { reference != null },
            algorithmVersion = "banlan-segment-v1/" + measured.segmentVersion + "/" + measured.analysis.algorithmVersion,
        ))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        BanlanMeasurement.Appearance
    } catch (_: OutOfMemoryError) {
        BanlanMeasurement.Appearance
    }
}

@Composable
private fun BanlanPhotoCanvas(
    bitmap: Bitmap,
    modifier: Modifier,
    box: BanlanRoi?,
    reference: ImagePoint?,
    onBoxChange: ((BanlanRoi) -> Unit)?,
    onReference: ((ImagePoint) -> Unit)?,
    measuredOutline: List<ImagePoint>,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val currentBox by rememberUpdatedState(box)
    val changeBox by rememberUpdatedState(onBoxChange)
    val pickReference by rememberUpdatedState(onReference)
    val canDrag = onBoxChange != null
    val canPick = onReference != null
    val description = when {
        canDrag -> "照片与框选范围"
        canPick -> "照片，点选一处正常皮肤"
        else -> "照片"
    }
    Canvas(
        modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF23202A))
            .semantics { contentDescription = description }
            .pointerInput(image, canDrag) {
                if (!canDrag) return@pointerInput
                var dragging: BanlanRoi? = null
                var corner: Int? = null
                detectDragGestures(
                    onDragStart = { start ->
                        val viewport = PhotoViewport.fit(size, image.width, image.height, 1f, Offset.Zero)
                        val rect = currentBox
                        corner = rect?.points?.map { (viewport.toCanvas(it) - start).getDistance() }
                            ?.let { distances -> distances.indices.minByOrNull(distances::get)
                                ?.takeIf { distances[it] <= 24.dp.toPx() } }
                        val point = viewport.toImage(start, image.width, image.height)
                        dragging = rect?.takeIf { corner != null || (point != null && it.contains(point)) }
                    },
                    onDrag = { change, amount ->
                        val rect = dragging ?: return@detectDragGestures
                        val viewport = PhotoViewport.fit(size, image.width, image.height, 1f, Offset.Zero)
                        val dx = amount.x / viewport.scale
                        val dy = amount.y / viewport.scale
                        val next = corner?.let { rect.resize(it, dx, dy, image.width, image.height) }
                            ?: rect.move(dx, dy, image.width, image.height)
                        dragging = next
                        if (next != rect) changeBox?.invoke(next)
                        change.consume()
                    },
                )
            }
            .pointerInput(image, canPick) {
                if (!canPick) return@pointerInput
                detectTapGestures { tap ->
                    val viewport = PhotoViewport.fit(size, image.width, image.height, 1f, Offset.Zero)
                    viewport.toImage(tap, image.width, image.height)?.let { pickReference?.invoke(it) }
                }
            },
    ) {
        val viewport = PhotoViewport.fit(IntSize(size.width.toInt(), size.height.toInt()), image.width, image.height, 1f, Offset.Zero)
        withTransform({
            translate(viewport.origin.x, viewport.origin.y)
            scale(viewport.scale, viewport.scale, pivot = Offset.Zero)
        }) { drawImage(image) }
        box?.let {
            val start = viewport.toCanvas(ImagePoint(it.left, it.top))
            val dimensions = Size((it.right - it.left) * viewport.scale, (it.bottom - it.top) * viewport.scale)
            drawRect(Color.Black.copy(alpha = .68f), start, dimensions, style = Stroke(5.dp.toPx()))
            drawRect(Color(0xFFB9A7FF), start, dimensions, style = Stroke(2.dp.toPx()))
            if (canDrag) it.points.forEach { point ->
                val center = viewport.toCanvas(point)
                drawCircle(Color(0xFF312058), 8.dp.toPx(), center)
                drawCircle(Color.White, 5.dp.toPx(), center)
            }
        }
        if (measuredOutline.size >= 3) {
            val edge = androidx.compose.ui.graphics.Path().apply {
                val first = viewport.toCanvas(measuredOutline.first())
                moveTo(first.x, first.y)
                measuredOutline.drop(1).forEach {
                    val point = viewport.toCanvas(it)
                    lineTo(point.x, point.y)
                }
                close()
            }
            drawPath(edge, Color.Black, style = Stroke(4.dp.toPx()))
            drawPath(edge, Color.White, style = Stroke(2.dp.toPx()))
        }
        reference?.let {
            val center = viewport.toCanvas(it)
            drawCircle(Color(0xFF312058), 9.dp.toPx(), center)
            drawCircle(Color(0xFF4FD1C5), 6.dp.toPx(), center)
        }
    }
}

internal enum class BanlanReviewTag(val key: String, val label: String, val feeling: Boolean = false) {
    SUN("sun", "日晒"),
    SEASON("season", "换季"),
    CARE("care", "护肤或外用"),
    OTHER("other", "其他"),
    PAIN("pain", "疼痛", true),
    FLUID("fluid", "渗液", true),
    QUICK_GROWTH("quick-growth", "短期内迅速变大", true),
}

/** 沿用原单标签草稿格式，多标签用稳定 key 集合编码。 */
internal fun banlanReviewMode(photoOnly: Boolean, tag: BanlanReviewTag?): String =
    banlanReviewMode(photoOnly, setOfNotNull(tag))

internal fun banlanReviewMode(photoOnly: Boolean, tags: Set<BanlanReviewTag>): String =
    "banlan-review:${if (photoOnly) "photo" else "measure"}:${BanlanReviewTag.entries.filter { it in tags }.joinToString("+") { it.key }}"

internal fun banlanReviewTags(mode: String): Set<BanlanReviewTag> {
    if (!mode.startsWith("banlan-review:photo:") && !mode.startsWith("banlan-review:measure:")) return emptySet()
    val keys = mode.substringAfterLast(':').split('+').toSet()
    return BanlanReviewTag.entries.filterTo(linkedSetOf()) { it.key in keys }
}

internal fun banlanReviewTag(mode: String): BanlanReviewTag? = banlanReviewTags(mode).firstOrNull()

internal fun CaptureDraftEntity.hasBanlanLiveMarkerGate(): Boolean =
    !referenceOnly && banlanOrigin == "CAMERA_LIVE" && !deviceModel.startsWith("相册导入") &&
        EditorDraftSnapshot.decode(editorState)?.doctorLiveMarkerGatePassed == true

internal fun AnalysisResult.fitsBanlanRoi(maxAreaMm2: Double): Boolean =
    isValid && failureReason == null && maxAreaMm2.isFinite() &&
        areaMm2?.let { it.isFinite() && it > 0.0 && it <= Math.nextUp(maxAreaMm2) } == true &&
        colorDifference?.let { it.isFinite() && it >= 0.0 } == true &&
        lesionColor?.let { it.l.isFinite() && it.a.isFinite() && it.b.isFinite() } == true

internal data class BanlanRoi(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    // Integer sample bounds follow the measurement's pixel grid. The shared detail check uses a 3×3 stencil.
    val pixelWidth get() = ceil(right).toInt() - ceil(left).toInt()
    val pixelHeight get() = ceil(bottom).toInt() - ceil(top).toInt()
    val hasDetailPixels get() = pixelWidth >= 3 && pixelHeight >= 3
    val areaPx get() = (right.toDouble() - left) * (bottom.toDouble() - top)
    val points get() = listOf(ImagePoint(left, top), ImagePoint(right, top), ImagePoint(right, bottom), ImagePoint(left, bottom))

    fun contains(point: ImagePoint): Boolean = point.x in left..right && point.y in top..bottom

    fun move(dx: Float, dy: Float, width: Int, height: Int): BanlanRoi {
        val x = dx.coerceIn(-left, width - right)
        val y = dy.coerceIn(-top, height - bottom)
        return BanlanRoi(left + x, top + y, right + x, bottom + y)
    }

    fun resize(corner: Int, dx: Float, dy: Float, width: Int, height: Int): BanlanRoi {
        val leftSide = corner == 0 || corner == 3
        val topSide = corner == 0 || corner == 1
        return copy(
            left = if (leftSide) (left + dx).coerceIn(0f, right) else left,
            top = if (topSide) (top + dy).coerceIn(0f, bottom) else top,
            right = if (leftSide) right else (right + dx).coerceIn(left, width.toFloat()),
            bottom = if (topSide) bottom else (bottom + dy).coerceIn(top, height.toFloat()),
        )
    }

    fun intersects(sticker: List<ImagePoint>): Boolean = overlapsConvex(points, sticker)

    companion object {
        fun restore(points: List<ImagePoint>, width: Int, height: Int): BanlanRoi? {
            if (points.size != 4 || points.any { it.x !in 0f..width.toFloat() || it.y !in 0f..height.toFloat() }) return null
            val box = BanlanRoi(points[0].x, points[0].y, points[2].x, points[2].y)
            return box.takeIf { it.points == points && it.left <= it.right && it.top <= it.bottom }
        }
    }
}

internal fun banlanReferenceIsValid(
    point: ImagePoint, roi: BanlanRoi, sticker: List<ImagePoint>, width: Int, height: Int,
): Boolean {
    if (!(point.x >= 0f && point.x < width && point.y >= 0f && point.y < height)) return false
    val pixel = ImagePoint(point.x.toInt().toFloat(), point.y.toInt().toFloat())
    return !roi.contains(point) && !roi.contains(pixel) &&
        !overlapsConvex(listOf(point), sticker) && !overlapsConvex(listOf(pixel), sticker)
}

/** Project onto normals from both shapes so a crossing edge is detected even with every vertex outside. */
private fun overlapsConvex(first: List<ImagePoint>, second: List<ImagePoint>): Boolean {
    if (first.isEmpty() || second.isEmpty()) return false
    fun separates(polygon: List<ImagePoint>): Boolean = polygon.indices.any { i ->
        val a = polygon[i]
        val b = polygon[(i + 1) % polygon.size]
        val dx = b.x.toDouble() - a.x
        val dy = b.y.toDouble() - a.y
        fun project(point: ImagePoint) = dx * point.y - dy * point.x
        first.maxOf(::project) < second.minOf(::project) || second.maxOf(::project) < first.minOf(::project)
    }
    return !separates(first) && !separates(second)
}

/** 将算法建议转为复核框，保证可用于现有的小贴排除和测量流程。 */
internal fun suggestBanlanRoi(image: Bitmap, verified: BanlanInspection.Verified, algorithms: AlgorithmModules): BanlanRoi? {
    val points = algorithms.lesionBox.suggest(image, verified.sticker) ?: return null
    return BanlanRoi.restore(points, image.width, image.height)
        ?.takeIf { it.hasDetailPixels && !it.intersects(verified.sticker) }
}

/** 暂无明确建议时提供可拖动的起始框。 */
private fun defaultBanlanRoi(width: Int, height: Int, sticker: List<ImagePoint>): BanlanRoi {
    val halfWidth = width / 6f
    val halfHeight = height / 6f
    fun around(x: Float, y: Float) = BanlanRoi(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
    val center = around(width / 2f, height / 2f)
    if (!center.intersects(sticker)) return center
    return listOf(
        around(halfWidth, height / 2f), around(width - halfWidth, height / 2f),
        around(width / 2f, halfHeight), around(width / 2f, height - halfHeight),
    ).firstOrNull { !it.intersects(sticker) } ?: center
}
