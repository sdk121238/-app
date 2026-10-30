/** 可插拔相机来源的稳定标识，具体厂商 SDK 由各自适配器负责。 */
package com.example.vitiligo.camera

import android.graphics.Bitmap
import kotlinx.coroutines.flow.StateFlow

/** 本地手机相机和外接 Orbbec 相机共用后续照片分析与离线保存。 */
enum class CameraSource { PHONE_CAMERAX, ORBBEC }

/** 厂商适配器对上层统一暴露连接状态、最新彩色帧与释放入口。 */
interface CameraSourceAdapter : AutoCloseable {
    val state: StateFlow<CameraSourceStatus>
    val latestBitmap: StateFlow<Bitmap?>
    fun connect()
}
