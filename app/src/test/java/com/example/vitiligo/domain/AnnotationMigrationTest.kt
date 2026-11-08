/** JVM 迁移契约测试：只添加可空列，不允许重建或清空旧采集表。 */
package com.example.vitiligo.domain

import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.vitiligo.data.local.VitiligoDatabase
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

class AnnotationMigrationTest {
    /** 验证版本升级仅增加可空标注列，不破坏旧采集数据。 */
    @Test fun migrationTwoToThreeOnlyAddsNullableAnnotationColumn() {
        val statements = mutableListOf<String>()
        val database = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java),
        ) { _, method, arguments ->
            // 仅替代 SQLite 执行边界；实际迁移逻辑仍由生产代码执行。
            check(method.name == "execSQL" && arguments?.size == 1) { "意外数据库操作：${method.name}" }
            statements.add(arguments!![0] as String)
            null
        } as SupportSQLiteDatabase

        val migration = VitiligoDatabase.MIGRATION_2_3
        assertEquals(2, migration.startVersion)
        assertEquals(3, migration.endVersion)
        migration.migrate(database)
        assertEquals(listOf("ALTER TABLE captures ADD COLUMN annotation TEXT"), statements)
    }
}
