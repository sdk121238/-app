package com.example.vitiligo.data.local

import java.io.File

/** 使用规范路径限制私有目录，拒绝目录本身、越界路径以及指向目录外的符号链接。 */
internal fun capturePhotoFile(directory: File, path: String): File {
    require(path.isNotBlank()) { "原图路径不能为空" }
    val root = directory.canonicalFile.toPath()
    val file = File(path).canonicalFile
    require(file.toPath() != root && file.toPath().startsWith(root)) { "原图必须位于 captures 目录内" }
    return file
}

/** 调用方在数据库事务中读取全部剩余引用；任一引用无法解析时保守保留照片。 */
internal fun deleteUnreferencedCapturePhoto(directory: File, path: String, references: List<String>): Boolean =
    runCatching {
        val file = capturePhotoFile(directory, path)
        if (references.any { File(it).canonicalFile == file }) return@runCatching true
        !file.exists() || (file.isFile && file.delete())
    }.getOrDefault(false)
