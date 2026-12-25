package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.algorithms.SkinDifference
import com.example.vitiligo.algorithms.SkinPoint
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** 分析附属于采集目录，随原始 ZIP 导出和删除，不改动拍摄时间或面积记录。 */
internal object SkinIndexStore {
    private const val FILE = "skin-indices.json"
    data class Selection(val target: SkinPoint, val reference: SkinPoint, val radius: Int)

    /** 保存版本、实际波长、原图坐标、区域均值和指数，失败时保留上一份。 */
    fun save(folder: File, cube: SpectralCube, result: SkinDifference) {
        val gson = GsonBuilder().serializeNulls().setPrettyPrinting().create()
        val json = gson.toJsonTree(result).asJsonObject.apply {
            addProperty("width", cube.width)
            addProperty("height", cube.height)
            addProperty("kind", "experimental_same_image_difference")
            addProperty("units", "dimensionless")
            addProperty("savedAtEpochMs", System.currentTimeMillis())
        }
        val temp = File.createTempFile("skin-", ".tmp", folder)
        try {
            temp.writeText(gson.toJson(json))
            Files.move(temp.toPath(), File(folder, FILE).toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    /** 只恢复位置和半径，重新打开时始终从原始波段复算。 */
    fun read(folder: File, cube: SpectralCube, version: String): Selection? {
        val file = File(folder, FILE)
        if (!file.isFile) return null
        return runCatching {
            val json = JsonParser.parseString(file.readText()).asJsonObject
            require(json["version"].asString == version && json["width"].asInt == cube.width && json["height"].asInt == cube.height)
            fun point(key: String): SkinPoint {
                val center = json.getAsJsonObject(key).getAsJsonObject("center")
                return SkinPoint(center["x"].asInt, center["y"].asInt)
            }
            Selection(point("target"), point("reference"), json["radiusPx"].asInt)
        }.getOrNull()
    }
}
