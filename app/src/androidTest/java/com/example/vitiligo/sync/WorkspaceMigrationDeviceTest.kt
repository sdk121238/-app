package com.example.vitiligo.sync

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.vitiligo.data.local.VitiligoDatabase
import com.example.vitiligo.data.repository.RoomPatientRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** 使用真实旧版 SQLite 数据库验证升级后保留离线病例、采集、草稿和同步状态。 */
@RunWith(AndroidJUnit4::class)
class WorkspaceMigrationDeviceTest {
    /** 验证第四版数据库升级后保留离线记录，并补齐未知网络字段。 */
    @Test fun versionFourKeepsOfflineRecordsAndAddsUnknownNetworkFields() = verifyMigration(4)

    /** 验证第五版数据库升级后新增患者字段且保留已有同步状态。 */
    @Test fun versionFiveAddsPatientFieldsAndPreservesSyncState() = verifyMigration(5)

    /** 按指定旧版本创建真实数据库并迁移，核对业务数据与同步状态。 */
    private fun verifyMigration(oldVersion: Int) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name).apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            old.execSQL("CREATE TABLE patients (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, birthDate TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, version INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE lesions (id TEXT NOT NULL PRIMARY KEY, patientId TEXT NOT NULL, bodySite TEXT NOT NULL, note TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE captures (id TEXT NOT NULL PRIMARY KEY, lesionId TEXT NOT NULL, imagePath TEXT NOT NULL, capturedAt INTEGER NOT NULL, markerId TEXT, markerWidthMm REAL, pixelsPerMm REAL, calibrationQuality REAL, areaMm2 REAL, labL REAL, labA REAL, labB REAL, colorDifference REAL, algorithmVersion TEXT, analysisValid INTEGER, analysisFailureReason TEXT, deviceModel TEXT NOT NULL, syncStatus TEXT NOT NULL, version INTEGER NOT NULL, calibrationColorReferences TEXT, calibrationSwatchRgb TEXT, calibrationColorCorrection TEXT, annotation TEXT)")
            old.execSQL("CREATE TABLE upload_tasks (id TEXT NOT NULL PRIMARY KEY, captureId TEXT NOT NULL, status TEXT NOT NULL, attempts INTEGER NOT NULL, lastError TEXT)")
            old.execSQL("CREATE TABLE capture_drafts (captureId TEXT NOT NULL PRIMARY KEY, lesionId TEXT NOT NULL, imagePath TEXT NOT NULL, deviceModel TEXT NOT NULL, capturedAt INTEGER NOT NULL, editorState TEXT, referenceOnly INTEGER NOT NULL, qualityNote TEXT)")
            old.execSQL("INSERT INTO patients VALUES ('p','旧患者',NULL,123,123,1)")
            old.execSQL("INSERT INTO patients VALUES ('birthday','生日患者','2000-11-05',456,789,3)")
            old.execSQL("INSERT INTO lesions VALUES ('l','p','手背','',123,123)")
            old.execSQL("INSERT INTO lesions VALUES ('a','p','足背','',123,500)")
            old.execSQL("INSERT INTO captures (id,lesionId,imagePath,capturedAt,deviceModel,syncStatus,version) VALUES ('c','l','/private/old.png',123,'旧手机','PENDING',1)")
            old.execSQL("INSERT INTO upload_tasks VALUES ('upload-c','c','PENDING',0,NULL)")
            old.execSQL("INSERT INTO capture_drafts VALUES ('d','l','/private/draft.png','旧手机',124,'saved-editor',1,'仅供参考')")
            if (oldVersion == 5) {
                old.execSQL("ALTER TABLE captures ADD COLUMN source TEXT NOT NULL DEFAULT 'UNKNOWN'")
                old.execSQL("ALTER TABLE captures ADD COLUMN assetKind TEXT NOT NULL DEFAULT 'UNKNOWN'")
                old.execSQL("ALTER TABLE captures ADD COLUMN referenceOnly INTEGER")
                old.execSQL("ALTER TABLE captures ADD COLUMN qualityNote TEXT")
                old.execSQL("ALTER TABLE captures ADD COLUMN metadataJson TEXT NOT NULL DEFAULT '{}'")
                old.execSQL("CREATE TABLE remote_resources (`key` TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL, resourceId TEXT NOT NULL, revision INTEGER NOT NULL, json TEXT NOT NULL)")
                old.execSQL("CREATE TABLE sync_operations (`key` TEXT NOT NULL PRIMARY KEY, method TEXT NOT NULL, path TEXT NOT NULL, body TEXT, idempotencyKey TEXT, etag TEXT, errorCode TEXT)")
                old.execSQL("CREATE TABLE sync_values (`key` TEXT NOT NULL PRIMARY KEY, value TEXT NOT NULL)")
                old.execSQL("INSERT INTO sync_values VALUES ('cursor','preserved-cursor')")
                old.execSQL("INSERT INTO sync_operations VALUES ('PATIENT:p','PATCH','/patients/p','{}',NULL,'\"9\"',NULL)")
            }
            old.version = oldVersion
        }
        val db = Room.databaseBuilder(context, VitiligoDatabase::class.java, name)
            .addMigrations(VitiligoDatabase.MIGRATION_4_5, VitiligoDatabase.MIGRATION_5_6,
                VitiligoDatabase.MIGRATION_6_7, VitiligoDatabase.MIGRATION_7_8, VitiligoDatabase.MIGRATION_8_9,
                VitiligoDatabase.MIGRATION_9_10, VitiligoDatabase.MIGRATION_10_11).build()
        try {
            assertEquals("旧患者", db.patients().get("p")!!.name)
            assertEquals(1, db.lesions().get("a")?.ordinal)
            assertEquals(2, db.lesions().get("l")?.ordinal)
            val lesion = requireNotNull(db.lesions().get("l"))
            db.lesions().upsert(lesion.copy(createdAt = 99, ordinal = null))
            assertEquals(2, db.lesions().get("l")?.ordinal)
            val patient = db.patients().get("p")!!
            assertNull(patient.phoneNumber); assertNull(patient.gender)
            assertNull(patient.birthYearMonth); assertNull(patient.attendingDoctorId)
            val repository = RoomPatientRepository(db.patients(), db)
            val local = requireNotNull(repository.get("p"))
            assertNull(local.hospitalChartNumber)
            repository.save(local.copy(hospitalChartNumber = "OPD-0091"))
            db.patients().upsert(patient.copy(name = "同步后"))
            val synced = requireNotNull(repository.get("p"))
            assertEquals("同步后", synced.name)
            assertEquals("OPD-0091", synced.hospitalChartNumber)
            assertEquals(local.systemNumber, synced.systemNumber)
            repository.save(synced.copy(hospitalChartNumber = null))
            assertNull(repository.get("p")?.hospitalChartNumber)
            val birthday = db.patients().get("birthday")!!
            assertEquals("2000-11-05", birthday.birthDate)
            assertEquals("2000-11", birthday.birthYearMonth)
            assertEquals(456L, birthday.createdAt); assertEquals(789L, birthday.updatedAt); assertEquals(3, birthday.version)
            db.openHelper.readableDatabase.query("PRAGMA table_info(patients)").use { columns ->
                val names = mutableSetOf<String>()
                while (columns.moveToNext()) names.add(columns.getString(columns.getColumnIndexOrThrow("name")))
                assertFalse(names.contains("age")); assertFalse(names.contains("attendingDoctorName"))
            }
            if (oldVersion == 5) {
                assertEquals("preserved-cursor", db.sync().value("cursor")!!.value)
                assertEquals("PATCH", db.sync().operation("PATIENT:p")!!.method)
            }
            val capture = db.captures().get("c")!!
            assertEquals("/private/old.png", capture.imagePath)
            assertEquals("UNKNOWN", capture.source)
            assertEquals("UNKNOWN", capture.assetKind)
            assertNull(capture.referenceOnly)
            assertEquals("{}", capture.metadataJson)
            assertEquals("saved-editor", db.drafts().get("d")!!.editorState)
            assertNull(db.drafts().get("d")!!.replacesCaptureId)
            assertTrue(db.sync().resources().isEmpty())
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM upload_tasks").use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
        } finally { db.close(); context.deleteDatabase(name) }
    }
}
