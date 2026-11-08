/** 重开草稿后必须恢复原图点位、人工确认和步骤；损坏数据不应被解释为有效轮廓。 */
package com.example.vitiligo.domain
import com.example.vitiligo.camera.EditorDraftSnapshot
import com.example.vitiligo.domain.model.ImagePoint
import org.junit.Assert.*
import org.junit.Test
class EditorDraftSnapshotTest {
    /** 验证草稿编码往返恢复所有编辑字段。 */
    @Test fun roundTripRestoresEveryEditingField() {
        val original=EditorDraftSnapshot(listOf(ImagePoint(1f,2f),ImagePoint(10f,2f),ImagePoint(8f,9f)),listOf(ImagePoint(1f,1f),ImagePoint(20f,1f)),ImagePoint(22f,4f),"20.5","算法|版本/一",true,true,2,"reference")
        assertEquals(original,EditorDraftSnapshot.decode(original.encode()))
    }
    /** 验证空草稿可从第一步继续编辑。 */
    @Test fun emptyDraftCanResumeAtFirstStep() { val draft=EditorDraftSnapshot();assertEquals(draft,EditorDraftSnapshot.decode(draft.encode())) }
    /** 验证截断载荷、空输入与未知版本均被安全拒绝。 */
    @Test fun invalidOrTruncatedPayloadIsRejected() { assertNull(EditorDraftSnapshot.decode("v1|1,2"));assertNull(EditorDraftSnapshot.decode(null));assertNull(EditorDraftSnapshot.decode("v2|||||||||")) }
    /** 验证非有限坐标无法恢复成可用草稿。 */
    @Test fun nonFiniteCoordinateIsRejected() { assertNull(EditorDraftSnapshot.decode(EditorDraftSnapshot(points=listOf(ImagePoint(Float.NaN,2f))).encode())) }
    /** 验证越界编辑步骤无法恢复成合法状态。 */
    @Test fun invalidStepIsRejected() { assertNull(EditorDraftSnapshot.decode(EditorDraftSnapshot(step=7).encode())) }
}
