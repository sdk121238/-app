/** 最小构建冒烟测试：确认 Android 插件生成了有效应用 ID，模块测试运行环境可启动。 */
package com.example.vitiligo

import org.junit.Assert.assertTrue
import org.junit.Test

class BuildSmokeTest {
    @Test
    fun testRuntimeCanLoadApplicationPackage() {
        assertTrue(BuildConfig.APPLICATION_ID.isNotBlank())
    }
}
