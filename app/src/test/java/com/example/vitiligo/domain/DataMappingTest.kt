/** 持久化映射回归测试，确保分析无效时的解释文本往返保存后仍可展示。 */
package com.example.vitiligo.domain

import com.example.vitiligo.data.local.*
import com.example.vitiligo.domain.model.*
import org.junit.Assert.assertEquals
import org.junit.Test

class DataMappingTest {
    /** 验证采集映射保留失败原因，供界面解释无效分析。 */
    @Test fun captureMappingPreservesFailureReason() {
        val original = CaptureRecord("c1", "l1", "private/c1.jpg", 1L, analysis = AnalysisResult(isValid = false, failureReason = "缺少标定贴"), deviceModel = "test")
        assertEquals("缺少标定贴", original.toEntity().toDomain().analysis?.failureReason)
    }
}
