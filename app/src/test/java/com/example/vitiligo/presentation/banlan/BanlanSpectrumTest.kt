package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.CaptureRecord
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 用已知像素验证归档回读、来源隔离及单次计数。 */
class BanlanSpectrumTest {
    @get:Rule val temp = TemporaryFolder()
    private val name = "20261214-162109-349"
    private val phone = CaptureRecord("id", "spot", "phone.jpg", 20L,
        deviceModel = "phone", source = "CAMERA_LIVE", metadataJson = """{"banlanTag":"日晒"}""")

    @Test fun jointPreservesPhoneAndCannotLinkTwice() {
        val joint = phone.withSpectrum(name, 30L, 15)
        assertEquals(phone.id, joint.id)
        assertEquals(phone.imagePath, joint.imagePath)
        assertEquals(phone.capturedAt, joint.capturedAt)
        assertEquals("日晒", joint.banlanDetails()?.get("banlanTag")?.asString)
        assertEquals(name, joint.spectralName)
        assertTrue(BanlanPhotoFilter.SPECTRAL.accepts(joint))
        assertTrue(BanlanPhotoFilter.JOINT.accepts(joint))
        assertFalse(BanlanPhotoFilter.APPEARANCE.accepts(joint))
        assertTrue(runCatching { joint.withSpectrum(name, 31L, 15) }.isFailure)
        assertTrue(runCatching { phone.copy(source = "ALBUM_IMPORT").withSpectrum(name, 30L, 15) }.isFailure)
    }

    @Test fun spectralIsNeverAMeasurementOrAnAppearancePhoto() {
        val row = phone.copy(source = "MATESPEC", assetKind = "MSI")
        assertEquals(listOf(BanlanPhotoFilter.ALL, BanlanPhotoFilter.SPECTRAL),
            BanlanPhotoFilter.entries.filter { it.accepts(row) })
        assertNull(banlanMeasurementChange(phone, row))
    }

    @Test fun cubeReadsOneBandAtATimeAndRejectsTruncatedFiles() {
        for (big in 0..1) {
            val folder = temp.newFolder()
            File(folder, "test.hdr").writeText("""ENVI
samples = 2
lines = 1
bands = 2
header offset = 4
interleave = BSQ
data type = 4
byte order = $big
wavelength units = Nanometers
wavelength = {420,
 570}""")
            val data = File(folder, "test.bsq")
            data.writeBytes(ByteBuffer.allocate(20).order(if (big == 1) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN)
                .putInt(99).putFloat(0f).putFloat(1f).putFloat(2f).putFloat(1f).array())
            val cube = SpectralCube.open(folder)
            assertEquals("570 nm", cube.label(1))
            assertArrayEquals(intArrayOf(-16777216, -1), cube.pixels(0))
            assertArrayEquals(intArrayOf(-1, -16777216), cube.pixels(1))
            assertTrue(runCatching { cube.pixels(2) }.isFailure)
            data.writeBytes(ByteArray(19))
            assertTrue(runCatching { SpectralCube.open(folder) }.isFailure)
        }
    }

    @Test fun multilineMetadataAndIndividualFileErrors() {
        val folder = temp.newFolder()
        fun failure() = assertThrows(IllegalArgumentException::class.java) { SpectralCube.open(folder) }.message.orEmpty()
        assertTrue("HDR" in failure())
        File(folder, "nbl.HDR").writeText("""ENVI
description = { first
bands = 99
}
samples = 1
lines = 1
bands = 3
data type = 4
interleave = bsq
wavelength = { 545, 660,
  840, }
wavelength units = Nanometers
bbl = {1,
1, 0}
""")
        assertTrue("BSQ" in failure())
        val data = File(folder, "nbl.BSQ")
        data.writeBytes(ByteArray(11))
        assertTrue("长度不足" in failure())
        data.writeBytes(ByteArray(12))
        assertEquals(listOf(545.0, 660.0, null), SpectralCube.open(folder).wavelengthsNm)
    }

    @Test fun cleanupLeavesUnrelatedAcquisitionsAlone() {
        val root = temp.newFolder()
        val file = root.spectralFolder(name).apply { mkdir() }
        File(file, "capture-metadata.json").writeText("{}")
        val other = File(root, "unrelated").apply { mkdir() }
        assertEquals(listOf(file), root.completedSpectra())
        assertEquals(1, root.removeSpectra(listOf(name, "../unrelated")))
        assertFalse(file.exists())
        assertTrue(other.exists())
    }
}
