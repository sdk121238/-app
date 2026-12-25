package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.*
import com.google.gson.Gson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.abs

/** 保存参考统计，绝不保存验证画面。有效期从原暗场算起，验证不能无限续期。 */
internal object CalibrationPolicy {
    const val MAX_AGE = 24 * 60 * 60 * 1000L
    const val CHECK_INTERVAL = 30 * 60 * 1000L

    fun usable(profile: WhiteCalibration, now: Long): Boolean = runCatching {
        val d = profile.dark
        val w = profile.white
        require(d.time > 0 && d.time <= w.time && w.time <= now && now - d.time < MAX_AGE)
        require(d.width > 0 && d.height > 0 && d.settings.exposureMs.isNotBlank())
        require((d.bands + w.bands).all { it.mean.isFinite() && it.deviation.isFinite() && it.deviation >= 0 })
        SpectralMetrics.calibrate(d, w)
        true
    }.getOrDefault(false)

    /** 必须逐波段通过亮度漂移和均匀性检查，不允许平均后抵消。 */
    fun verify(profile: WhiteCalibration, sample: SpectralReference, now: Long): Double {
        require(usable(profile, now)) { "原校准已过期，请重做黑白校准。" }
        SpectralMetrics.calibrate(profile.dark, sample)
        val drift = sample.bands.indices.maxOf { abs(profile.correct(it, sample.bands[it].mean) - 1.0) }
        require(drift <= .10000001) { "白板偏差超过 10%，请检查距离、光照和反光，重试或重做黑白校准。" }
        return drift
    }
}

internal data class VerifiedCalibration(val key: String?, val profile: WhiteCalibration, val checked: Long) {
    fun matches(device: String?, settings: OpticalSettings?, now: Long) =
        key == device && profile.white.settings == settings && now >= checked &&
            now - checked < CalibrationPolicy.CHECK_INTERVAL && CalibrationPolicy.usable(profile, now)
}

/** 单设备最近一次完整校准。文件名为设备指纹摘要，目录不参与系统备份。 */
internal class CalibrationStore(private val root: File) {
    private val gson = Gson()
    private data class Record(val version: Int, val key: String, val profile: WhiteCalibration)

    fun load(key: String, now: Long): WhiteCalibration? = runCatching {
        val file = File(root, "$key.json")
        if (!file.isFile) return null
        val record = gson.fromJson(file.readText(), Record::class.java)
        record.profile.takeIf { record.version == 1 && record.key == key && CalibrationPolicy.usable(it, now) }
    }.getOrNull()

    fun save(key: String, profile: WhiteCalibration) {
        root.mkdirs()
        val tmp = File.createTempFile("reference-", ".tmp", root)
        try {
            tmp.writeText(gson.toJson(Record(1, key, profile)))
            Files.move(tmp.toPath(), File(root, "$key.json").toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally { tmp.delete() }
    }
}
