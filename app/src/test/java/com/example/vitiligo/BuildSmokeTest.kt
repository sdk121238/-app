/** 最小构建冒烟测试：确认 Android 插件生成了有效应用 ID，模块测试运行环境可启动。 */
package com.example.vitiligo

import org.junit.Assert.assertTrue
import org.junit.Test

class BuildSmokeTest {
    /** 验证 JVM 测试运行时能够加载应用包配置。 */
    @Test
    fun testRuntimeCanLoadApplicationPackage() {
        assertTrue(BuildConfig.APPLICATION_ID.isNotBlank())
    }
}
