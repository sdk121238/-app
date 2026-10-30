/** Room 数据库入口：集中声明本地实体、版本和 DAO；升级时必须保留已有患者与采集数据。 */
package com.example.vitiligo.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [PatientEntity::class, LesionEntity::class, CaptureEntity::class, UploadTaskEntity::class], version = 3, exportSchema = false)
abstract class VitiligoDatabase : RoomDatabase() {
    /** 患者表访问对象。 */
    abstract fun patients(): PatientDao
    /** 病灶表访问对象。 */
    abstract fun lesions(): LesionDao
    /** 采集及分析结果表访问对象。 */
    abstract fun captures(): CaptureDao
    /** 待同步任务表访问对象。 */
    abstract fun uploads(): UploadTaskDao

    companion object {
        /** 从数据库 1 升到 2：仅添加可空颜色标定列，旧记录无需回填且不会丢失。 */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE captures ADD COLUMN calibrationColorReferences TEXT")
                db.execSQL("ALTER TABLE captures ADD COLUMN calibrationSwatchRgb TEXT")
                db.execSQL("ALTER TABLE captures ADD COLUMN calibrationColorCorrection TEXT")
            }
        }

        /** 从数据库 2 升到 3：追加可空标注文本列，旧记录自然读取为 null，保留所有历史数据。 */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE captures ADD COLUMN annotation TEXT")
            }
        }
    }
}
