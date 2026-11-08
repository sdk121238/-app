package com.example.vitiligo.sync

import com.example.vitiligo.data.sync.P0Mapping
import com.example.vitiligo.data.local.toDomain
import com.example.vitiligo.data.local.toEntity
import com.example.vitiligo.domain.model.*
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

/** 接口回归：防止本地路径泄露、未知值变成假值、响应字段回传创建接口。 */
class P0MappingTest {
    /** 验证省略的标定可选列表经 Room 往返后仍保持缺失语义。 */
    @Test fun omittedCalibrationOptionalListsStayStableAcrossRoomEntityRoundTrip() {
        val remote = JsonParser.parseString("""{"id":"c","lesionId":"l","imageFileId":"f","capturedAt":1234,"deviceModel":"remote","revision":9,"source":"CAMERA","assetKind":"CAPTURE_IMAGE","referenceOnly":null,"calibration":{"markerId":"m","markerWidthMm":20,"pixelsPerMm":3,"qualityScore":0.7},"analysis":{"algorithmVersion":"remote-v1","isValid":false},"annotation":{"points":[],"imageWidth":20,"imageHeight":12,"edited":false},"metadata":{}}""").asJsonObject
        val record = P0Mapping.capture(remote, "/cached.png")
        val calibration = requireNotNull(record.calibration)
        assertEquals(emptyList<LabColor>(), calibration.colorReference)
        assertEquals(emptyList<RgbColor>(), calibration.swatchRgb)
        assertNull(calibration.colorCorrection)
        val before = P0Mapping.captureCreate(record, "f")
        val after = P0Mapping.captureCreate(record.toEntity().toDomain(), "f")
        assertEquals(before, after)
        assertTrue(before["calibration"].asJsonObject["colorReference"].isJsonArray)
        assertTrue(before["calibration"].asJsonObject["swatchRgb"].isJsonArray)
        assertTrue(before["analysis"].asJsonObject["areaMm2"].isJsonNull)
        assertFalse(before["analysis"].asJsonObject["isValid"].asBoolean)
        assertTrue(before["annotation"].asJsonObject["segmentationVersion"].isJsonNull)
    }

    /** 验证已有标定列表及校正数据经远端和 Room 往返后保留。 */
    @Test fun presentCalibrationListsAndCorrectionSurviveRemoteAndRoomRoundTrip() {
        val remote = JsonParser.parseString("""{"id":"c","lesionId":"l","imageFileId":"f","capturedAt":1234,"deviceModel":"remote","revision":9,"source":"CAMERA","assetKind":"CAPTURE_IMAGE","referenceOnly":null,"calibration":{"markerId":"m","markerWidthMm":20,"pixelsPerMm":3,"qualityScore":0.7,"colorReference":[{"l":50,"a":2,"b":3}],"swatchRgb":[{"r":20,"g":40,"b":60}],"colorCorrection":{"redScale":1,"redOffset":2,"greenScale":3,"greenOffset":4,"blueScale":5,"blueOffset":6}},"analysis":null,"annotation":null,"metadata":{}}""").asJsonObject
        val record = P0Mapping.capture(remote, "/cached.png")
        val calibration = requireNotNull(record.calibration)
        assertEquals(listOf(LabColor(50.0, 2.0, 3.0)), calibration.colorReference)
        assertEquals(listOf(RgbColor(20, 40, 60)), calibration.swatchRgb)
        assertEquals(ColorCorrection(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), calibration.colorCorrection)
        assertEquals(P0Mapping.captureCreate(record, "f"), P0Mapping.captureCreate(record.toEntity().toDomain(), "f"))
    }

    /** 验证创建载荷保留嵌套未知值及显式采集来源。 */
    @Test fun nestedUnknownValuesAndExplicitSourceSurviveCreate() {
        val record = CaptureRecord("c", "l", "/private/photo.png", 1234,
            calibration = CalibrationInfo("marker", 20.0, 3.0, qualityScore = 0.7),
            analysis = AnalysisResult(isValid = false, failureReason = "未知"),
            deviceModel = "相册导入", source = "CAMERA", referenceOnly = false,
            annotation = LesionAnnotation(emptyList(), 20, 20))
        val json = P0Mapping.captureCreate(record, "f")
        assertEquals("CAMERA", json["source"].asString)
        assertFalse(json["referenceOnly"].asBoolean)
        assertTrue(json["calibration"].asJsonObject["colorCorrection"].isJsonNull)
        assertTrue(json["analysis"].asJsonObject["areaMm2"].isJsonNull)
        assertTrue(json["annotation"].asJsonObject["segmentationVersion"].isJsonNull)
        assertFalse(json["analysis"].asJsonObject["isValid"].asBoolean)
        assertEquals("UNKNOWN", json["assetKind"].asString)
        assertEquals("{}", json["metadata"].toString())
    }

    /** 验证非法质量分数直接被拒绝，不会被修正为合法值。 */
    @Test fun invalidQualityScoreIsRejectedRatherThanMadeValid() {
        for (score in listOf(-0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY)) {
            val record = CaptureRecord("c", "l", "/x", 1,
                calibration = CalibrationInfo("m", 20.0, 3.0, qualityScore = score),
                deviceModel = "phone")
            assertThrows(IllegalArgumentException::class.java) { P0Mapping.captureCreate(record, "f") }
        }
    }

    /** 验证远端版本收敛不溢出，创建载荷只包含白名单字段。 */
    @Test fun remoteRevisionClampsWithoutOverflowAndCreateUsesWhitelist() {
        val json = JsonParser.parseString("""{"id":"p","name":"测试","birthDate":null,"createdAt":12,"updatedAt":34,"revision":9223372036854775807}""").asJsonObject
        val patient = P0Mapping.patient(json)
        assertEquals(Int.MAX_VALUE, patient.version)
        assertNull(patient.birthDate)
        assertEquals(setOf("id", "name", "birthDate", "clientCreatedAt", "phoneNumber", "gender", "birthYearMonth", "attendingDoctorId"), P0Mapping.patientCreate(patient).keySet())
        val lesion = Lesion("l", "p", "手臂", "", 12, 34)
        val outbound = P0Mapping.lesionCreate(lesion)
        assertEquals(setOf("id", "patientId", "bodySite", "note", "clientCreatedAt"), outbound.keySet())
        assertEquals(lesion, P0Mapping.lesion(JsonParser.parseString("""{"id":"l","patientId":"p","bodySite":"手臂","note":"","createdAt":12,"updatedAt":34,"revision":5}""").asJsonObject))
    }

    /** 验证采集创建保留未知值，且使用文件标识替代本地路径。 */
    @Test fun captureCreateKeepsUnknownAndUsesFileIdInsteadOfPath() {
        val record = CaptureRecord("c", "l", "/private/photo.png", 1234, deviceModel = "相册导入 · phone")
        val json = P0Mapping.captureCreate(record, "file-1")
        assertEquals("file-1", json["imageFileId"].asString)
        assertFalse(json.has("imagePath"))
        assertFalse(json.has("version"))
        assertTrue(json["referenceOnly"].isJsonNull)
        assertTrue(json["analysis"].isJsonNull)
        assertEquals("GALLERY", json["source"].asString)
        assertFalse(json.toString().contains("/private"))
    }

    /** 验证患者创建不发送服务端版本，并保留可空生日。 */
    @Test fun patientCreateOmitsServerRevisionAndRetainsNullableBirthday() {
        val json = P0Mapping.patientCreate(Patient("p", "测试", null, 1234, version = 7))
        assertTrue(json["birthDate"].isJsonNull)
        assertEquals(1234, json["clientCreatedAt"].asLong)
        assertFalse(json.has("revision")); assertFalse(json.has("createdAt"))
    }

    /** 验证远端空分析保持为空，同时保留采集元数据。 */
    @Test fun remoteCaptureNullAnalysisRemainsNullAndKeepsMetadata() {
        val json = JsonParser.parseString("""{"id":"c","lesionId":"l","imageFileId":"f","capturedAt":1234,"deviceModel":"remote","revision":9,"contentRevision":3,"source":"GALLERY","assetKind":"CAPTURE_IMAGE","referenceOnly":null,"analysis":null,"calibration":null,"annotation":null,"metadata":{"originalCapturedAt":null}}""").asJsonObject
        val record = P0Mapping.capture(json, "/cached.png")
        assertNull(record.analysis)
        val outbound = P0Mapping.captureCreate(record, "f")
        assertTrue(outbound["referenceOnly"].isJsonNull)
        assertTrue(outbound["metadata"].asJsonObject["originalCapturedAt"].isJsonNull)
        assertEquals(SyncStatus.SYNCED, record.syncStatus)
    }
}
