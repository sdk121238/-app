package com.example.vitiligo.data.local

import androidx.sqlite.db.SupportSQLiteDatabase
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

/** JVM 执行真实迁移方法并校验全部列契约；不伪装成 Android SQLite 集成测试。 */
class CaptureDraftV4MigrationContractTest {
    /** 验证迁移只新增草稿表，且列定义与 Room 契约一致。 */
    @Test fun migrationAddsOnlyDraftTableWithMatchingRoomColumns() {
        val statements = mutableListOf<String>()
        val db = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, arguments ->
            check(method.name == "execSQL" && arguments?.size == 1) { "意外迁移操作：${method.name}" }
            statements.add(arguments!![0] as String)
            null
        } as SupportSQLiteDatabase
        val migration = VitiligoDatabase.MIGRATION_3_4
        assertEquals(3, migration.startVersion)
        assertEquals(4, migration.endVersion)
        migration.migrate(db)
        // 精确限定唯一建表语句，防止删除旧表、修改历史列或遗漏可空性及主键。
        assertEquals(listOf(
            "CREATE TABLE IF NOT EXISTS `capture_drafts` (`captureId` TEXT NOT NULL, `lesionId` TEXT NOT NULL, `imagePath` TEXT NOT NULL, `deviceModel` TEXT NOT NULL, `capturedAt` INTEGER NOT NULL, `editorState` TEXT, `referenceOnly` INTEGER NOT NULL, `qualityNote` TEXT, PRIMARY KEY(`captureId`))",
        ), statements)
    }
}
