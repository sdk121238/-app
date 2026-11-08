package com.example.vitiligo.data.sync

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.security.MessageDigest

/** 与 Android 无关的同步不变量：隔离工作区、保留语义 null、校验文件和游标。 */
object SyncRules {
    /** 同一页只处理每个资源的最终版本，避免为已删除的历史图片申请下载权限。 */
    fun latestChanges(changes: List<JsonObject>): List<JsonObject> = changes.groupBy {
        "${it["entityType"].asString}:${it["entityId"].asString}"
    }.values.map { events -> events.maxBy { it["revision"].asLong } }
    /** 对服务器地址与用户标识求摘要，生成隔离工作区键。 */
    fun workspace(baseUrl: String, userId: String): String = sha256((baseUrl + "\n" + userId).toByteArray())
    /** 按 JSON 结构比较请求正文，并保留空正文的语义。 */
    fun sameBody(a: String?, b: String?): Boolean = if (a == null || b == null) a == b
        else JsonParser.parseString(a) == JsonParser.parseString(b)
    /** 读取非空同步游标，缺失时要求重新同步。 */
    fun nextCursor(page: JsonObject): String = page.get("nextCursor")?.takeUnless { it.isJsonNull }?.asString
        ?.takeIf { it.isNotEmpty() } ?: error("服务器没有返回同步游标，请重新同步")
    /** 计算字节内容的 SHA-256 摘要，生成稳定的工作区标识等键值。 */
    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    /** 分块计算文件的 SHA-256 摘要，校验原图时避免将整张图片读入内存。 */
    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val buffer = ByteArray(64 * 1024); while (true) {
            val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count)
        } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    /** 同时核对文件大小和摘要，拒绝不完整或不匹配的图片。 */
    fun verifyFile(file: File, expectedSize: Long, expectedHash: String) {
        require(file.length() == expectedSize && sha256(file) == expectedHash.lowercase()) { "图片大小或校验和不一致，未保存到历史" }
    }
}
