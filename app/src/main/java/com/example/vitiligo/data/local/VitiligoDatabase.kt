/** Room 数据库入口：集中声明本地实体、版本和 DAO；升级时必须保留已有患者与采集数据。 */
package com.example.vitiligo.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [PatientEntity::class, LesionEntity::class, CaptureEntity::class, UploadTaskEntity::class, CaptureDraftEntity::class,
    RemoteResourceEntity::class, SyncOperationEntity::class, SyncValueEntity::class,
    ClinicPlan::class, ClinicConsent::class, ClinicConclusion::class, ClinicAudit::class,
    PatientArchive::class, LesionOrdinal::class, PatientChartNumber::class], version = 11, exportSchema = false)
abstract class VitiligoDatabase : RoomDatabase() {
    /** 患者表访问对象。 */
    abstract fun patients(): PatientDao
    /** 病灶表访问对象。 */
    abstract fun lesions(): LesionDao
    /** 采集及分析结果表访问对象。 */
    abstract fun captures(): CaptureDao
    /** 待同步任务表访问对象。 */
    abstract fun uploads(): UploadTaskDao
    /** 持久化采集草稿表访问对象。 */
    abstract fun drafts(): DraftDao
    /** 提供远端基线、持久化请求及同步状态的访问入口。 */
    abstract fun sync(): SyncDao
    /** 提供本机门诊记录与审计的访问入口。 */
    abstract fun clinic(): ClinicDao

    companion object {
        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE capture_drafts ADD COLUMN replacesCaptureId TEXT")
            }
        }

        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE capture_drafts ADD COLUMN banlanOrigin TEXT")
            }
        }

        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS patient_chart_numbers (patientId TEXT NOT NULL PRIMARY KEY, hospitalChartNumber TEXT NOT NULL)")
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE lesions ADD COLUMN ordinal INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS patient_archives (patientId TEXT NOT NULL PRIMARY KEY)")
                db.execSQL("CREATE TABLE IF NOT EXISTS lesion_ordinals (lesionId TEXT NOT NULL PRIMARY KEY, patientId TEXT NOT NULL, ordinal INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_lesion_ordinals_patientId_ordinal ON lesion_ordinals (patientId, ordinal)")
                db.execSQL("""
                    INSERT INTO lesion_ordinals (lesionId, patientId, ordinal)
                    SELECT l.id, l.patientId, 1 + (
                        SELECT COUNT(*) FROM lesions earlier WHERE earlier.patientId = l.patientId
                        AND (earlier.createdAt < l.createdAt OR (earlier.createdAt = l.createdAt AND earlier.id < l.id))
                    ) FROM lesions l
                """.trimIndent())
                db.execSQL("UPDATE lesions SET ordinal = (SELECT n.ordinal FROM lesion_ordinals n WHERE n.lesionId = lesions.id)")
            }
        }

        /** 新增本机门诊表，不修改已有病例、采集或同步记录。 */
        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            /** 创建预约、知情同意、采集结论及独立审计表。 */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS clinic_plans (patientId TEXT NOT NULL, dueAt INTEGER NOT NULL, completedAt INTEGER, PRIMARY KEY(patientId))")
                db.execSQL("CREATE TABLE IF NOT EXISTS clinic_consents (id TEXT NOT NULL, patientId TEXT NOT NULL, documentVersion TEXT NOT NULL, signer TEXT NOT NULL, recordedAt INTEGER NOT NULL, revoked INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_clinic_consents_patientId ON clinic_consents (patientId)")
                db.execSQL("CREATE TABLE IF NOT EXISTS clinic_conclusions (captureId TEXT NOT NULL, patientId TEXT NOT NULL, assessment TEXT NOT NULL, note TEXT NOT NULL, recordedAt INTEGER NOT NULL, PRIMARY KEY(captureId))")
                db.execSQL("CREATE TABLE IF NOT EXISTS clinic_audit (id TEXT NOT NULL, actorId TEXT NOT NULL, action TEXT NOT NULL, targetId TEXT NOT NULL, recordedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_clinic_audit_targetId_action_recordedAt ON clinic_audit (targetId, action, recordedAt)")
            }
        }

        /** 适配 API 1.1：保存出生信息，不保存计算所得年龄或医生展示摘要。 */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            /** 添加患者联系与医生字段，并从有效完整生日回填出生年月。 */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE patients ADD COLUMN phoneNumber TEXT")
                db.execSQL("ALTER TABLE patients ADD COLUMN gender TEXT")
                db.execSQL("ALTER TABLE patients ADD COLUMN birthYearMonth TEXT")
                db.execSQL("ALTER TABLE patients ADD COLUMN attendingDoctorId TEXT")
                db.execSQL("UPDATE patients SET birthYearMonth = substr(birthDate, 1, 7) WHERE birthDate IS NOT NULL AND length(birthDate) = 10 AND birthDate GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]'")
            }
        }
        /** 只追加可空/默认值列及同步附表，旧照片和病例保持不变。 */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            /** 追加采集归档属性和同步状态表，为已有离线记录提供兼容默认值。 */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE captures ADD COLUMN source TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE captures ADD COLUMN assetKind TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("ALTER TABLE captures ADD COLUMN referenceOnly INTEGER")
                db.execSQL("ALTER TABLE captures ADD COLUMN qualityNote TEXT")
                db.execSQL("ALTER TABLE captures ADD COLUMN metadataJson TEXT NOT NULL DEFAULT '{}'")
                db.execSQL("CREATE TABLE IF NOT EXISTS remote_resources (`key` TEXT NOT NULL, kind TEXT NOT NULL, resourceId TEXT NOT NULL, revision INTEGER NOT NULL, json TEXT NOT NULL, PRIMARY KEY(`key`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_operations (`key` TEXT NOT NULL, method TEXT NOT NULL, path TEXT NOT NULL, body TEXT, idempotencyKey TEXT, etag TEXT, errorCode TEXT, PRIMARY KEY(`key`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_values (`key` TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(`key`))")
            }
        }
        /** 从数据库 3 升到 4：新增草稿表，保留全部患者、历史及队列。 */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            /** 新建持久化草稿表，使未完成的采集在重启后仍可恢复。 */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `capture_drafts` (`captureId` TEXT NOT NULL, `lesionId` TEXT NOT NULL, `imagePath` TEXT NOT NULL, `deviceModel` TEXT NOT NULL, `capturedAt` INTEGER NOT NULL, `editorState` TEXT, `referenceOnly` INTEGER NOT NULL, `qualityNote` TEXT, PRIMARY KEY(`captureId`))")
            }
        }

        /** 从数据库 1 升到 2：仅添加可空颜色标定列，旧记录无需回填且不会丢失。 */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            /** 为采集表追加可空颜色参考及校正字段，兼容已有历史记录。 */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE captures ADD COLUMN calibrationColorReferences TEXT")
                db.execSQL("ALTER TABLE captures ADD COLUMN calibrationSwatchRgb TEXT")
                db.execSQL("ALTER TABLE captures ADD COLUMN calibrationColorCorrection TEXT")
            }
        }

        /** 从数据库 2 升到 3：追加可空标注文本列，旧记录自然读取为 null，保留所有历史数据。 */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            /** 为历史采集追加可空轮廓字段，旧记录保持无标注状态。 */
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE captures ADD COLUMN annotation TEXT")
            }
        }
    }
}
