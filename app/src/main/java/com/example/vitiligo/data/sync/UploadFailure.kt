package com.example.vitiligo.data.sync

import com.example.vitiligo.data.remote.BackendException

/** Persist stable reason codes in the existing lastError column. */
internal enum class UploadFailure(val automaticRetry: Boolean = false) {
    NETWORK(true),
    TEMPORARY(true),
    SIGN_IN,
    PERMISSION,
    PARENT,
    CONFLICT,
    MISSING_IMAGE,
    INVALID_IMAGE,
    INVALID_RECORD,
    UNAVAILABLE,
    UNKNOWN;

    companion object {
        fun from(error: Exception): UploadFailure = when (error) {
            is UploadProblem -> error.reason
            is BackendException -> when {
                error.status == 401 -> SIGN_IN
                error.status == 403 -> PERMISSION
                error.status == 404 || error.status == 412 -> CONFLICT
                error.status == 413 -> INVALID_IMAGE
                error.status == 0 -> NETWORK
                error.status in listOf(408, 429) || error.status >= 500 -> TEMPORARY
                error.code in listOf("UPLOAD_EXPIRED", "FILE_NOT_READY") -> TEMPORARY
                error.status in 400..499 -> INVALID_RECORD
                else -> UNKNOWN
            }
            is IllegalArgumentException -> INVALID_RECORD
            else -> UNKNOWN
        }

        fun fromStored(value: String?): UploadFailure = entries.firstOrNull { it.name == value }
            ?: when (value) {
                "本机原图缺失，无法上传" -> MISSING_IMAGE
                "图片尺寸超出服务器范围", "服务器仅支持100MiB以内JPEG/PNG图片", "文件超过允许大小" -> INVALID_IMAGE
                "网络暂不可用，请稍后重试" -> NETWORK
                "操作频繁，请稍后重试", "上传会话已中止，请重新同步", "服务器尚未确认图片，请重试" -> TEMPORARY
                "登录已过期，请重新登录" -> SIGN_IN
                "无法执行此操作" -> PERMISSION
                "资料已更新，请刷新后重试", "记录不存在或无法访问" -> CONFLICT
                "请检查填写的内容" -> INVALID_RECORD
                else -> UNKNOWN
            }
    }
}

internal class UploadProblem(val reason: UploadFailure, message: String) : IllegalStateException(message)
