package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.SkinSpectrum
import com.google.gson.JsonParser
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** 从本次落盘的 ENVI 数据还原灰度图，避免把快门前的取景帧误作采集结果。 */
internal class SpectralCube private constructor(
    override val width: Int, override val height: Int, val bands: Int, private val offset: Long,
    private val order: ByteOrder, private val file: File, override val wavelengthsNm: List<Double?>,
    private val ignored: Float?, val woodLamp: Boolean,
) : SkinSpectrum {
    fun label(index: Int) = wavelengthsNm[index]?.let { "${it.toString().removeSuffix(".0")} nm" } ?: "波段 ${index + 1}"

    /** 分析直接读取未拉伸的浮点信号，屏蔽 HDR 声明的无效值。 */
    override fun rawBand(index: Int): FloatBuffer {
        require(index in 0 until bands)
        val bytes = ByteArray(width * height * 4)
        RandomAccessFile(file, "r").use {
            it.seek(offset + index.toLong() * bytes.size)
            it.readFully(bytes)
        }
        val values = ByteBuffer.wrap(bytes).order(order).asFloatBuffer()
        if (ignored != null) for (i in 0 until values.limit()) {
            if (values[i] == ignored) values.put(i, Float.NaN)
        }
        return values
    }

    /** 灰度拉伸只供界面显示，不参与分析。 */
    fun pixels(index: Int): IntArray {
        val values = rawBand(index)
        var low = Float.POSITIVE_INFINITY
        var high = Float.NEGATIVE_INFINITY
        for (i in 0 until values.limit()) {
            val v = values[i]
            if (v.isFinite()) {
                low = minOf(low, v)
                high = maxOf(high, v)
            }
        }
        require(low.isFinite()) { "这个波段没有有效像素" }
        return IntArray(width * height) { i ->
            val v = values[i]
            val g = when {
                !v.isFinite() -> 0
                high == low -> 128
                else -> ((v.toDouble() - low) * 255 / (high.toDouble() - low)).toInt().coerceIn(0, 255)
            }
            0xff000000.toInt() or (g * 0x010101)
        }
    }

    companion object {
        /** 逐字段读取 ENVI，包括跨行花括号列表。避免 Android 和 JVM 正则语法差异。 */
        private fun headerFields(text: String): Map<String, String> = buildMap {
            val lines = text.removePrefix("\uFEFF").lineSequence().iterator()
            while (lines.hasNext()) {
                val line = lines.next().trim()
                if (line.startsWith(';') || '=' !in line) continue
                val key = line.substringBefore('=').trim().lowercase()
                val value = StringBuilder(line.substringAfter('=').trim())
                if (value.startsWith("{")) {
                    while ('}' !in value && lines.hasNext()) value.append(' ').append(lines.next().trim())
                    require('}' in value) { "HDR 中 $key 的列表没有结束，请检查头文件是否完整。" }
                }
                put(key, value.toString())
            }
        }

        /** 当前相机输出 32 位浮点 BSQ。其他排列不猜测解码，仍可从设备管理导出。 */
        fun open(folder: File): SpectralCube {
            val files = requireNotNull(folder.listFiles()) { "无法访问本次光谱的保存目录。" }
            fun singleFile(ext: String): File {
                val matches = files.filter { it.isFile && it.extension.equals(ext, true) }
                require(matches.isNotEmpty()) { "未找到 $ext 文件，请检查采集是否保存完成。" }
                require(matches.size == 1) { "发现多个 $ext 文件，无法确定本次采集。" }
                return matches.first()
            }
            val header = singleFile("HDR")
            val data = singleFile("BSQ")
            val fields = headerFields(header.readText())
            fun number(key: String) = requireNotNull(fields[key]?.toIntOrNull()) { "HDR 缺少 $key 或数值无效。" }
            require(number("data type") == 4 && fields["interleave"].equals("bsq", true)) {
                "暂不支持这种光谱格式，目前可读取 32 位浮点 BSQ。"
            }
            val w = number("samples")
            val h = number("lines")
            val n = number("bands")
            val start = requireNotNull((fields["header offset"] ?: "0").toLongOrNull()) { "HDR 数据偏移无效。" }
            require(w > 0 && h > 0 && w.toLong() * h <= 4194304 && n in 1..1024 && start >= 0) {
                "HDR 中的尺寸、波段数或数据偏移不受支持。"
            }
            val needed = w.toLong() * h * n * 4
            require(data.length() - start >= needed) {
                "BSQ 长度不足。需要 $needed 字节数据，文件共 ${data.length()} 字节，偏移 $start 字节。"
            }
            val order = when (fields["byte order"] ?: "0") {
                "0" -> ByteOrder.LITTLE_ENDIAN
                "1" -> ByteOrder.BIG_ENDIAN
                else -> throw IllegalArgumentException("HDR 字节序无效。")
            }
            fun list(key: String) = fields[key]?.takeIf { it.startsWith('{') }
                ?.substringAfter('{')?.substringBefore('}')?.trim()?.trimEnd(',')?.split(',')?.map { it.trim() }
            val scale = when (fields["wavelength units"]?.trim('{', '}', ' ')?.lowercase()) {
                "nm", "nanometer", "nanometers", "nanometres" -> 1.0
                "um", "µm", "μm", "micrometers", "micrometres", "microns" -> 1000.0
                else -> null
            }
            val wave = list("wavelength")
            val usable = list("bbl")
            val sdk = sdkWavelengths(folder, n)
            val wavelengths = List(n) { i ->
                val hdr = if (scale != null && wave?.size == n) wave[i].toDoubleOrNull()?.times(scale) else null
                val fromSdk = sdk.getOrNull(i)
                when {
                    "bbl" in fields && (usable?.size != n || usable[i].toDoubleOrNull() != 1.0) -> null
                    scale != null && "wavelength" in fields && hdr == null -> null
                    hdr != null && fromSdk != null && kotlin.math.abs(hdr - fromSdk) > 1.0 -> null
                    else -> (hdr ?: fromSdk)?.takeIf { it.isFinite() && it > 0 }
                }
            }
            val meta = File(folder,"capture-metadata.json")
            val wood = meta.isFile && runCatching {
                JsonParser.parseString(meta.readText()).asJsonObject["illumination"]?.asString == "WOOD_LAMP"
            }.getOrDefault(false)
            return SpectralCube(w, h, n, start, order, data, wavelengths, fields["data ignore value"]?.toFloatOrNull(), wood)
        }

        /** 兼容旧版厂商文本，仅接受完整且不重复的零起始索引，不按设备型号猜测波长。 */
        private fun sdkWavelengths(folder: File, count: Int): List<Double?> {
            val file = File(folder, "capture-metadata.json")
            if (!file.isFile) return emptyList()
            return runCatching {
                val json = JsonParser.parseString(file.readText()).asJsonObject
                val rows = json.getAsJsonArray("spectralBandsNm")?.map {
                    val row = it.asJsonObject
                    row["index"].asInt to row["nm"]?.asDouble
                } ?: Regex("""SpectralBand\(([^()]*)\)""").findAll(json["bandMetadata"].asString).map {
                    val values = it.groupValues[1].split(',').associate { part ->
                        part.substringBefore('=').trim() to part.substringAfter('=').trim()
                    }
                    values.getValue("index").toInt() to values["wavelengthNm"]?.toDoubleOrNull()
                }.toList()
                require(rows.size == count && rows.map { it.first }.sorted() == (0 until count).toList())
                rows.sortedBy { it.first }.map { it.second }
            }.getOrDefault(emptyList())
        }
    }
}
