package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.*
import com.google.gson.GsonBuilder
import java.io.File

/** 保存快门时的真实设置和参考快照，历史曲线不读取后来拍摄的参考。 */
internal data class SpectralReport(
    val settings: OpticalSettings?, val calibration: WhiteCalibration?,
    val quality: CaptureQuality, val note: String?,
    val verifiedAt: Long? = null,
    val rawClipping: RawClipping? = null,
) {
    companion object {
        private const val FILE = "spectral-report.json"
        private val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()

        fun create(folder: File, settings: OpticalSettings?, candidate: WhiteCalibration?, checked: Long? = null): SpectralReport {
            val cube = SpectralCube.open(folder)
            val calibration = candidate?.takeIf { settings != null && SpectralMetrics.matches(it.white, cube, settings) }
            val note = if ((candidate != null || checked != null) && calibration == null) "参数或波段已变化，请重新校准。" else null
            val report = SpectralReport(settings, calibration, SpectralMetrics.assess(cube, calibration), note, checked?.takeIf { calibration != null }, RawClipping.read(folder))
            File(folder, FILE).writeText(gson.toJson(report))
            return report
        }

        /** 旧版仅有原始数据时仍可评价并画出原始信号曲线。 */
        fun read(folder: File, cube: SpectralCube): SpectralReport {
            val file = File(folder, FILE)
            if (file.isFile) runCatching {
                val saved = gson.fromJson(file.readText(), SpectralReport::class.java)
                require(saved.quality.bands.size == cube.bands && saved.quality.version == "spectral-qc-1")
                saved.calibration?.let { profile ->
                    require(SpectralMetrics.matches(profile.white, cube, requireNotNull(saved.settings)))
                    SpectralMetrics.calibrate(profile.dark, profile.white)
                }
                require(saved.quality.calibrated == (saved.calibration != null))
                return saved
            }
            return SpectralReport(null, null, SpectralMetrics.assess(cube),
                if (file.isFile) "原校准信息不可用，已切换到原始信号。" else null)
        }
    }
}
