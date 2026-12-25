package com.example.vitiligo.presentation.banlan

import android.content.Context
import android.graphics.Bitmap
import androidx.room.withTransaction
import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.data.sync.PatientWorkspace
import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.SyncStatus
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val folderFormat = Regex("[0-9]{8}-[0-9]{6}-[0-9]{3}")
internal val Context.spectralRoot get() = File(filesDir, "spectral-captures")
internal val CaptureRecord.spectralOnly get() = source == "MATESPEC"
internal val CaptureRecord.hasSpectrum get() = spectralOnly || assetKind == "PHONE_MSI"
internal val CaptureRecord.spectralName: String? get() = if (!hasSpectrum) null else
    banlanDetails()?.get("spectralFolder")?.asString?.takeIf(folderFormat::matches)

internal fun CaptureRecord.recordLabel() = when {
    hasSpectrum && banlanDetails()?.get("woodLamp")?.asBoolean == true ->
        if (spectralOnly) "伍德灯光谱" else "联合 · 伍德灯"
    spectralOnly -> "光谱拍摄"
    hasSpectrum -> "联合拍摄"
    isBanlanMeasured() -> "已测量"
    else -> "只记下样子"
}

/** 目录名来自设备采集时间，限定在本机光谱目录的直接子目录。 */
internal fun File.spectralFolder(name: String): File {
    require(folderFormat.matches(name))
    val child = File(this, name)
    require(child.canonicalFile.parentFile == canonicalFile && child.canonicalFile.name == name)
    return child
}

internal fun File.completedSpectra() = listFiles().orEmpty().filter {
    folderFormat.matches(it.name) && it.canonicalFile == it.absoluteFile && File(it, "capture-metadata.json").isFile
}.sortedByDescending { it.name }

/** 只清理已确认删除的采集，保留其他小斑点和独立采集的数据。 */
internal fun File.removeSpectra(names: Collection<String>) = names.distinct().count { name ->
    runCatching {
        val folder = spectralFolder(name)
        !folder.exists() || folder.deleteRecursively()
    }.getOrDefault(false).not()
}

internal fun SpectralCube.bitmap(index: Int) =
    Bitmap.createBitmap(pixels(index), width, height, Bitmap.Config.ARGB_8888)

/** 联合拍摄保留原手机照片、时间、分析及质控。只有本次实拍可附加光谱。 */
internal fun CaptureRecord.withSpectrum(name: String, time: Long, count: Int): CaptureRecord {
    require(!hasSpectrum && source in setOf("CAMERA", "CAMERA_LIVE") && time >= capturedAt)
    val json = requireNotNull(banlanDetails())
    json.addProperty("spectralFolder", name)
    json.addProperty("spectralTime", time)
    json.addProperty("spectralBands", count)
    return copy(assetKind = "PHONE_MSI", metadataJson = json.toString(), version = version + 1)
}

/** 每份原始文件只允许归档一次，旧记录按真实拍摄时间进入足迹。 */
internal suspend fun PatientWorkspace.linkSpectrum(
    folder: File, spotId: String, phoneId: String?, index: Int,
): String = withContext(Dispatchers.IO) {
    val cube = SpectralCube.open(folder)
    val json = JsonParser.parseString(File(folder, "capture-metadata.json").readText()).asJsonObject
    val time = json["capturedAtEpochMs"].asLong
    val name = folder.name
    require(folderFormat.matches(name) && time > 0)
    val thumb = if (phoneId == null) cube.bitmap(index) else null
    try {
        database.withTransaction {
            check(database.lesions().get(spotId)?.patientId == BANLAN_OWNER_ID) { "小斑点已不存在" }
            val dao = database.captures()
            check(dao.all().none { it.toDomain().spectralName == name }) { "这次采集已经关联过了" }
            val record = if (phoneId != null) {
                val phone = requireNotNull(dao.get(phoneId)).toDomain()
                check(phone.lesionId == spotId && database.drafts().getReplacement(phoneId) == null)
                phone.withSpectrum(name, time, cube.bands)
            } else {
                val id = "msi-$name"
                check(dao.get(id) == null)
                directory.mkdirs()
                val image = File(directory, "$id.png")
                image.outputStream().use { check(requireNotNull(thumb).compress(Bitmap.CompressFormat.PNG, 100, it)) }
                val details = JsonObject().apply {
                    addProperty("spectralFolder", name)
                    addProperty("spectralBands", cube.bands)
                    addProperty("previewBand", index)
                }
                CaptureRecord(id, spotId, image.path, time, deviceModel = "MateSpec Thumb",
                    syncStatus = SyncStatus.LOCAL_ONLY, source = "MATESPEC", assetKind = "MSI",
                    referenceOnly = true, metadataJson = details.toString())
            }
            val tagged = if (!cube.woodLamp) record else {
                val metadata = requireNotNull(record.banlanDetails())
                metadata.addProperty("woodLamp", true)
                record.copy(metadataJson = metadata.toString())
            }
            captures.save(tagged)
            record.id
        }
    } finally { thumb?.recycle() }
}
