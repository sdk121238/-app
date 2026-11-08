package com.example.vitiligo.data.local

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 使用真实 JVM 文件系统验证完成后原图保护、共享引用和目录越界。 */
class CaptureDraftPhotoSafetyJvmTest {
    @get:Rule val temporary = TemporaryFolder()

    /** 验证已完成采集或其他草稿的引用可保护同一规范路径下的照片。 */
    @Test fun completedCaptureOrOtherDraftReferenceProtectsPhotoIncludingCanonicalAlias() {
        val root = temporary.newFolder("captures")
        val photo = File(root, "saved.jpg").apply { writeText("photo") }
        val alias = File(root, "../captures/saved.jpg").path
        assertTrue(deleteUnreferencedCapturePhoto(root, photo.path, listOf(alias)))
        assertTrue(photo.exists())
        assertTrue(deleteUnreferencedCapturePhoto(root, photo.path, emptyList()))
        assertFalse(photo.exists())
        assertTrue(deleteUnreferencedCapturePhoto(root, photo.path, emptyList()))
    }

    /** 验证清理不会删除目录本身或目录外的文件。 */
    @Test fun cleanupNeverDeletesOutsideFilesOrDirectoryItself() {
        val root = temporary.newFolder("captures")
        val outside = temporary.newFile("outside.jpg")
        val sibling = temporary.newFolder("captures-other")
        val siblingPhoto = File(sibling, "photo.jpg").apply { writeText("photo") }
        for (path in listOf(outside.path, File(root, "../outside.jpg").path, root.path, siblingPhoto.path)) {
            assertFalse(deleteUnreferencedCapturePhoto(root, path, emptyList()))
        }
        assertTrue(outside.exists())
        assertTrue(root.isDirectory)
        assertTrue(siblingPhoto.exists())
    }

    /** 验证照片路径消解父级片段后仍受所属目录约束。 */
    @Test fun canonicalPhotoPathNormalizesParentSegmentsAndRejectsOutside() {
        val root = temporary.newFolder("captures")
        assertEquals(File(root, "photo.jpg").canonicalFile, capturePhotoFile(root, File(root, "../captures/photo.jpg").path))
        assertThrows(IllegalArgumentException::class.java) { capturePhotoFile(root, File(root, "../outside.jpg").path) }
        assertThrows(IllegalArgumentException::class.java) { capturePhotoFile(root, "") }
    }
}
