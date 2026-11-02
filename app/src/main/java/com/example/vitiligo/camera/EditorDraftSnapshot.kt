/** 草稿编辑状态的纯 Kotlin 编解码：记录原图坐标和复核进度，不依赖 Compose 或 Android JSON 桩。 */
package com.example.vitiligo.camera

import com.example.vitiligo.domain.model.ImagePoint
import java.util.Base64

data class EditorDraftSnapshot(
    val points: List<ImagePoint> = emptyList(), val scale: List<ImagePoint> = emptyList(),
    val reference: ImagePoint? = null, val markerMm: String = "10", val segmentationVersion: String? = null,
    val edited: Boolean = false, val confirmed: Boolean = false, val step: Int = 0, val mode: String = "lesion",
) {
    fun encode(): String {
        fun text(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
        fun coords(p: List<ImagePoint>) = p.joinToString(";") { "${it.x},${it.y}" }
        return listOf("v1", coords(points), coords(scale), coords(listOfNotNull(reference)), text(markerMm),
            segmentationVersion?.let(::text) ?: "-", if (edited) "1" else "0", if (confirmed) "1" else "0", step.toString(), text(mode)).joinToString("|")
    }
    companion object {
        fun decode(value: String?): EditorDraftSnapshot? = runCatching {
            if (value == null || value.length > 150000) return null
            val f = value.split('|'); require(f.size == 10 && f[0] == "v1")
            fun text(s: String) = String(Base64.getDecoder().decode(s), Charsets.UTF_8)
            fun coords(s: String): List<ImagePoint> = if (s.isEmpty()) emptyList() else s.split(';').also { require(it.size <= 2000) }.map {
                val pair = it.split(','); require(pair.size == 2)
                ImagePoint(pair[0].toFloat(), pair[1].toFloat()).also { p -> require(p.x.isFinite() && p.y.isFinite() && p.x >= 0 && p.y >= 0) }
            }
            fun flag(s: String): Boolean { require(s == "0" || s == "1"); return s == "1" }
            val reference = coords(f[3]); require(reference.size <= 1)
            val scale = coords(f[2]); require(scale.size <= 2)
            val step = f[8].toInt(); require(step in 0..2)
            EditorDraftSnapshot(coords(f[1]), scale, reference.firstOrNull(), text(f[4]), if (f[5] == "-") null else text(f[5]), flag(f[6]), flag(f[7]), step, text(f[9]))
        }.getOrNull()
    }
}
