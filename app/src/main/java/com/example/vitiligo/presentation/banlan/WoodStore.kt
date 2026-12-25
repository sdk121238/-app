package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.*
import com.google.gson.Gson
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64

/** 原始和复核两份像素掩膜共用原图坐标。0 不确定、1 周围、2 蓝光增强候选。 */
internal data class WoodRecord(
    val width: Int, val height: Int, val version: String, val bands: List<SkinBand>,
    val automatic: String, val notice: String?, val reviewed: String? = null,
    val reviewedAt: Long? = null,
) {
    fun decode(data: String): ByteArray = Base64.getDecoder().decode(data).also {
        require(it.size == width * height && it.all { label -> label in 0..2 })
    }
}

/** 与 HDR/BSQ 同目录保存，现有 ZIP 和本机清理路径自动覆盖。 */
internal object WoodStore {
    private val gson = Gson()
    private const val NAME = "wood-segmentation.json"

    fun generate(folder: File, cube: SpectralCube, algorithm: WoodAlgorithm, stable: Boolean) {
        require(cube.woodLamp)
        val record = try {
            require(stable) { "相机参数未确认或发生变化，请固定参数后重拍。" }
            require((RawClipping.read(folder)?.fraction ?: 0.0) < .01) { "RAW 满码像素较多，请减少曝光后重拍。" }
            val result = algorithm.segment(cube)
            WoodRecord(cube.width,cube.height,result.version,result.bands,
                Base64.getEncoder().encodeToString(result.mask),result.notice)
        } catch (e: IllegalArgumentException) {
            WoodRecord(cube.width,cube.height,"unavailable",emptyList(),"",e.message)
        }
        write(folder,record)
    }

    fun read(folder: File, cube: SpectralCube): WoodRecord {
        require(cube.woodLamp)
        val record = gson.fromJson(File(folder,NAME).readText(),WoodRecord::class.java)
        require(record.width == cube.width && record.height == cube.height)
        require(record.automatic.isNotEmpty()) { record.notice ?: "本次无法自动分割。" }
        require(record.bands.size == 3 && record.bands.all { cube.wavelengthsNm.getOrNull(it.index) == it.nm })
        record.decode(record.automatic)
        record.reviewed?.let(record::decode)
        return record
    }

    fun confirm(folder: File, original: WoodRecord, mask: ByteArray): WoodRecord {
        val updated = original.copy(reviewed = Base64.getEncoder().encodeToString(mask),
            reviewedAt = System.currentTimeMillis())
        updated.decode(requireNotNull(updated.reviewed))
        write(folder,updated)
        return updated
    }

    private fun write(folder: File, record: WoodRecord) {
        val tmp = File.createTempFile("wood-",".tmp",folder)
        try {
            tmp.writeText(gson.toJson(record))
            Files.move(tmp.toPath(), File(folder,NAME).toPath(),StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
    }
}

/** 在原图坐标中插值画圆，限制在图像内，保留上一笔的独立快照。 */
internal object WoodBrush {
    fun stroke(input: ByteArray, w: Int, from: SkinPoint, to: SkinPoint, r: Int, label: WoodLabel): ByteArray {
        val mask = input.copyOf()
        val h = input.size / w
        val dx = to.x - from.x
        val dy = to.y - from.y
        val steps = maxOf(1,kotlin.math.abs(dx),kotlin.math.abs(dy))
        for (i in 0..steps) {
            val x = from.x + dx * i / steps
            val y = from.y + dy * i / steps
            for (py in maxOf(y-r,0)..minOf(y+r,h-1)) for (px in maxOf(x-r,0)..minOf(x+r,w-1)) {
                if ((px-x)*(px-x)+(py-y)*(py-y) <= r*r) mask[py*w+px] = label.code
            }
        }
        return mask
    }
}
