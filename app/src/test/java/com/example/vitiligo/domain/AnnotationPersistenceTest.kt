/** 标注持久化回归：覆盖完整元数据、旧记录及损坏文本，完全不依赖 Android JSON。 */
package com.example.vitiligo.domain

import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.data.local.toEntity
import com.example.vitiligo.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class AnnotationPersistenceTest {
    /** 构造可选标注的完整采集样本，复用持久化断言。 */
    private fun capture(annotation: LesionAnnotation? = null) = CaptureRecord(
        "capture", "lesion", "private/original.jpg", 123L,
        CalibrationInfo("marker", 10.0, 4.0, qualityScore = 0.95),
        AnalysisResult(areaMm2 = 12.5), "device", SyncStatus.PENDING, 7, annotation,
    )

    /** 构造带算法版本和人工编辑状态的标注样本。 */
    private fun annotation(version: String? = null, edited: Boolean = false) = LesionAnnotation(
        listOf(ImagePoint(0f, 0f), ImagePoint(12.25f, 3.5f), ImagePoint(100f, 80f)),
        100, 80, version, edited,
    )

    /** 验证采集及标注的全部元数据经持久化往返后保持一致。 */
    @Test fun fullCaptureAndAnnotationMetadataRoundTrip() {
        val original = capture(annotation("分割|v1;,+%\\\n\u0000😀", edited = true))
        assertNotNull(original.toEntity().annotation)
        assertEquals(original, original.toEntity().toDomain())
    }

    /** 验证空算法版本与缺失版本在持久化后仍可区分。 */
    @Test fun nullAndEmptyAlgorithmVersionsRemainDistinct() {
        for (version in listOf(null, "", "null", "-")) {
            val original = capture(annotation(version))
            assertEquals(original, original.toEntity().toDomain())
        }
    }

    /** 验证旧位置参数构造方式保持标注为空，兼容历史调用。 */
    @Test fun oldPositionalConstructorKeepsAnnotationNull() {
        val original = CaptureRecord("c", "l", "old.jpg", 1L, null, null, "device", SyncStatus.LOCAL_ONLY, 1)
        assertNull(original.annotation)
        assertNull(original.toEntity().annotation)
        assertEquals(original, original.toEntity().toDomain())
    }

    /** 验证空轮廓和有限极端坐标可以无损往返。 */
    @Test fun emptyPointsAndExtremeFiniteCoordinatesRoundTrip() {
        val values = listOf(
            LesionAnnotation(emptyList(), 1, 1),
            LesionAnnotation(listOf(ImagePoint(Float.MIN_VALUE, -0.0f)), 1, 1),
        )
        for (value in values) assertEquals(capture(value), capture(value).toEntity().toDomain())
    }

    /** 验证损坏标注不会导致其他采集字段丢失。 */
    @Test fun malformedAnnotationDoesNotLoseOtherCaptureFields() {
        val original = capture()
        val malformed = listOf(
            "", "garbage", "v2|100|80|0|-|1,2", "v1|100|80|0|-", "v1|100|80|0|-|1,2|extra",
            "v1|0|80|0|-|1,2", "v1|100|-1|0|-|1,2", "v1|x|80|0|-|1,2",
            "v1|2147483648|80|0|-|1,2", "v1|100|80|true|-|1,2",
            "v1|100|80|2|-|1,2", "v1|100|80|0|abc|1,2", "v1|100|80|0|zzzz|1,2",
            "v1|100|80|0|-|NaN,2", "v1|100|80|0|-|1,Infinity",
            "v1|100|80|0|-|1e1000,2", "v1|100|80|0|-|-1,2",
            "v1|100|80|0|-|100.01,2", "v1|100|80|0|-|1,80.01",
            "v1|100|80|0|-|1,2,3", "v1|100|80|0|-|1,nope",
            "v1|100|80|0|-|1,2;", "v1|100|80|0|-|1,2;;3,4",
            "v1|100|80|0|-|1,2;NaN,3;4,5",
        )
        for (text in malformed) {
            assertEquals("损坏文本：$text", original, original.toEntity().copy(annotation = text).toDomain())
        }
    }

    /** 验证已有第一版标注载荷仍能被读取。 */
    @Test fun knownVersionOnePayloadIsReadable() {
        val result = capture().toEntity().copy(annotation = "v1|100|80|1|00760031|0,0;100,80").toDomain()
        assertEquals(LesionAnnotation(listOf(ImagePoint(0f, 0f), ImagePoint(100f, 80f)), 100, 80, "v1", true), result.annotation)
    }

    /** 验证非法领域标注不会写入持久化结果。 */
    @Test fun invalidDomainAnnotationIsNotPersisted() {
        val valid = annotation()
        val invalid = listOf(
            valid.copy(imageWidth = 0), valid.copy(imageHeight = -1),
            valid.copy(points = listOf(ImagePoint(Float.NaN, 1f))),
            valid.copy(points = listOf(ImagePoint(1f, Float.NEGATIVE_INFINITY))),
            valid.copy(points = listOf(ImagePoint(Float.POSITIVE_INFINITY, 1f))),
            valid.copy(points = listOf(ImagePoint(-0.01f, 1f))),
            valid.copy(points = listOf(ImagePoint(100.01f, 1f))),
            valid.copy(points = listOf(ImagePoint(1f, -1f))),
            valid.copy(points = listOf(ImagePoint(1f, 81f))),
            // 大整数转 Float 会向上舍入，不能将超出真实图像边界的点当成合法点。
            LesionAnnotation(listOf(ImagePoint(16_777_216f, 0f)), 16_777_215, 1),
        )
        for (value in invalid) {
            val entity = capture(value).toEntity()
            assertNull(entity.annotation)
            assertEquals(capture(), entity.toDomain())
        }
    }
}
