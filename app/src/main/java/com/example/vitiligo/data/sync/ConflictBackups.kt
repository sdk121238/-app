package com.example.vitiligo.data.sync

import androidx.room.withTransaction
import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import com.google.gson.*
import kotlinx.coroutines.flow.first
import java.util.UUID

data class ConflictSummary(val key: String, val name: String, val reason: String)

/** 远端冲突/删除前冻结整个患者的本地版本；恢复时生成全新ID，绝不覆盖远端记录。 */
class ConflictBackups(private val db: VitiligoDatabase) {
    private val gson = GsonBuilder().serializeNulls().create()
    /** 冻结目标所属患者的档案、病灶、采集与草稿，供冲突后恢复。 */
    suspend fun save(kind: String, id: String, reason: String) {
        val patientId = when(kind) {
            "PATIENT" -> id
            "LESION" -> db.lesions().get(id)?.patientId
            "CAPTURE" -> db.captures().get(id)?.lesionId?.let { db.lesions().get(it)?.patientId }
            else -> null
        } ?: return
        val patient = db.patients().get(patientId) ?: return
        val lesions = db.lesions().all().filter { it.patientId == patientId }
        val lesionIds = lesions.map { it.id }.toSet()
        val captures = db.captures().all().filter { it.lesionId in lesionIds }
        val drafts = db.drafts().observeAll().first().filter { it.lesionId in lesionIds }
        val snapshot = JsonObject().apply {
            addProperty("reason", reason); addProperty("createdAt", System.currentTimeMillis())
            add("patient", gson.toJsonTree(patient)); add("lesions", gson.toJsonTree(lesions))
            add("captures", gson.toJsonTree(captures)); add("drafts", gson.toJsonTree(drafts))
        }
        db.sync().saveValue(SyncValueEntity("conflict:${UUID.randomUUID()}", snapshot.toString()))
    }
    /** 读取备份中的患者姓名与冲突原因，供界面列出可恢复项目。 */
    suspend fun list(): List<ConflictSummary> = db.sync().values("conflict:").map {
        val json = JsonParser.parseString(it.value).asJsonObject
        ConflictSummary(it.key, json["patient"].asJsonObject["name"].asString, json["reason"].asString)
    }
    /** 保留备份引用的原图，防止后续删除病例/草稿时误清理唯一副本。 */
    suspend fun imagePaths(): List<String> = db.sync().values("conflict:").flatMap { row ->
        val json = JsonParser.parseString(row.value).asJsonObject
        listOf("captures", "drafts").flatMap { key -> json[key].asJsonArray.map { it.asJsonObject["imagePath"].asString } }
    }
    /** 原有照片路径保持在本账号目录中；新病例可继续标注，再作为独立记录主动上传。 */
    suspend fun restore(key: String): String = db.withTransaction {
        require(key.startsWith("conflict:"))
        val json = JsonParser.parseString(requireNotNull(db.sync().value(key)) { "备份不存在" }.value).asJsonObject
        val patient = gson.fromJson(json["patient"], PatientEntity::class.java)
        val patientId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.patients().upsert(patient.copy(id = patientId, name = (patient.name.take(115) + "（本地恢复）"), createdAt = now, updatedAt = now, version = 1))
        val ids = mutableMapOf<String, String>()
        json["lesions"].asJsonArray.forEach {
            val lesion = gson.fromJson(it, LesionEntity::class.java)
            val newId = UUID.randomUUID().toString(); ids[lesion.id] = newId
            db.lesions().upsert(lesion.copy(id = newId, patientId = patientId, createdAt = now, updatedAt = now))
        }
        json["captures"].asJsonArray.forEach {
            val record = gson.fromJson(it, CaptureEntity::class.java)
            val newId = UUID.randomUUID().toString()
            db.captures().upsert(record.copy(id = newId, lesionId = requireNotNull(ids[record.lesionId]), syncStatus = "PENDING", version = 1))
            db.uploads().upsert(UploadTaskEntity("upload-$newId", newId, "PENDING", 0, null))
        }
        json["drafts"].asJsonArray.forEach {
            val draft = gson.fromJson(it, CaptureDraftEntity::class.java)
            db.drafts().upsert(draft.copy(captureId = UUID.randomUUID().toString(), lesionId = requireNotNull(ids[draft.lesionId])))
        }
        db.sync().deleteValue(key)
        patientId
    }
}
