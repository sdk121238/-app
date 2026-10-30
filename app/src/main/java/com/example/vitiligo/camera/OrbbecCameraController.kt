/** Orbbec Android Wrapper 的最小适配层：管理 USB 相机生命周期并向界面只暴露已复制的 RGB Bitmap。 */
package com.example.vitiligo.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.orbbec.obsensor.Config
import com.orbbec.obsensor.Device
import com.orbbec.obsensor.DeviceChangedCallback
import com.orbbec.obsensor.DeviceList
import com.orbbec.obsensor.FormatConvertFilter
import com.orbbec.obsensor.Frame
import com.orbbec.obsensor.FrameSet
import com.orbbec.obsensor.OBContext
import com.orbbec.obsensor.Pipeline
import com.orbbec.obsensor.types.ConvertFormat
import com.orbbec.obsensor.types.DeviceInfo
import com.orbbec.obsensor.types.FrameType
import com.orbbec.obsensor.types.Format
import com.orbbec.obsensor.types.StreamType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicLong

/** UI 可见的外接相机状态，不把厂商 Device/Pipeline 类型泄漏到 Compose 页面。 */
data class CameraSourceStatus(
    val message: String = "尚未连接 Orbbec 相机",
    val connected: Boolean = false,
    val deviceName: String? = null,
    val firmware: String? = null,
    val error: String? = null,
    val frameAtElapsedMs: Long = 0L,
)

/** 管理单个 Orbbec USB 设备；每个 SDK 帧在回调结束前复制为独立 Bitmap 并释放原生句柄。 */
class OrbbecCameraController(context: Context) : CameraSourceAdapter {
    private val appContext = context.applicationContext
    private val mutableState = MutableStateFlow(CameraSourceStatus())
    override val state: StateFlow<CameraSourceStatus> = mutableState
    private val mutableBitmap = MutableStateFlow<Bitmap?>(null)
    override val latestBitmap: StateFlow<Bitmap?> = mutableBitmap
    private val lastPublishedAt = AtomicLong(0)
    private var obContext: OBContext? = null
    private var device: Device? = null
    private var pipeline: Pipeline? = null
    private var converter: FormatConvertFilter? = null
    @Volatile private var closed = false

    private val deviceCallback = object : DeviceChangedCallback {
        override fun onDeviceAttach(deviceList: DeviceList) {
            try {
                if (device == null && deviceList.deviceCount > 0 && !closed) {
                    device = deviceList.getDevice(0)
                    startColorStream(device!!)
                }
            } catch (error: Exception) {
                publishError("连接 Orbbec 相机失败：${error.message ?: "SDK 初始化错误"}")
            } finally {
                deviceList.close()
            }
        }

        override fun onDeviceDetach(deviceList: DeviceList) {
            try {
                val activeUid = runCatching { device?.info?.uid }.getOrNull()
                val detached = (0 until deviceList.deviceCount).any { deviceList.getUid(it) == activeUid }
                if (detached) {
                    stopPipeline()
                    runCatching { device?.close() }
                    device = null
                    mutableBitmap.value = null
                    mutableState.value = CameraSourceStatus(message = "Orbbec 相机已断开")
                }
            } finally {
                deviceList.close()
            }
        }
    }

    /** 创建 SDK 上下文并主动查询一次，兼顾初始化前就已插入的设备。 */
    override fun connect() {
        if (closed || obContext != null) return
        mutableState.value = CameraSourceStatus(message = "正在等待 USB 授权或连接相机…")
        try {
            val context = OBContext(appContext, deviceCallback)
            obContext = context
            val devices = context.queryDevices()
            try {
                if (devices.deviceCount > 0 && device == null) {
                    device = devices.getDevice(0)
                    startColorStream(device!!)
                }
            } finally {
                devices.close()
            }
        } catch (error: Exception) {
            publishError("Orbbec SDK 初始化失败：${error.message ?: "请检查 USB 连接和授权"}")
        }
    }

    /** 优先启用设备默认彩色流；官方 Gemini 215 Wrapper 会按其支持的流配置协商格式。 */
    @Synchronized
    private fun startColorStream(activeDevice: Device) {
        if (closed || pipeline != null) return
        try {
            val info = activeDevice.info
            mutableState.value = CameraSourceStatus(
                message = "已连接 ${info.name} · 正在启动彩色流…",
                connected = true,
                deviceName = info.name,
                firmware = info.firmwareVersion,
            )
            val newPipeline = Pipeline(activeDevice)
            val config = Config()
            try {
                config.enableStream(StreamType.COLOR)
                converter = FormatConvertFilter()
                pipeline = newPipeline
                newPipeline.start(config) { frameSet -> consumeFrameSet(frameSet) }
            } finally {
                config.close()
            }
            mutableState.value = mutableState.value.copy(message = "Orbbec 彩色相机已就绪")
        } catch (error: Exception) {
            runCatching { pipeline?.close() }
            pipeline = null
            publishError("无法启动 Orbbec 彩色流：${error.message ?: "设备不支持所选配置"}")
        }
    }

    /** 限制 UI 更新频率；先复制 SDK 缓冲，再及时关闭 Frame/FrameSet，避免原生缓冲耗尽。 */
    private fun consumeFrameSet(frameSet: FrameSet) {
        try {
            if (closed) return
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastPublishedAt.get() < PREVIEW_INTERVAL_MS) return
            val color = frameSet.colorFrame ?: return
            try {
                val bitmap = decodeColorFrame(color) ?: return
                if (closed) return
                lastPublishedAt.set(now)
                mutableBitmap.value = bitmap
                mutableState.value = mutableState.value.copy(message = "Orbbec 彩色相机已就绪", error = null, frameAtElapsedMs = now)
            } finally {
                color.close()
            }
        } catch (error: Exception) {
            publishError("读取 Orbbec 图像帧失败：${error.message ?: "未知格式"}")
        } finally {
            frameSet.close()
        }
    }

    /** MJPEG 直接解码；YUV 类格式按实际输入选择官方转换滤镜，再复制到 Android Bitmap。 */
    private fun decodeColorFrame(colorFrame: com.orbbec.obsensor.ColorFrame): Bitmap? {
        val width = colorFrame.width
        val height = colorFrame.height
        if (width <= 0 || height <= 0) return null
        if (colorFrame.format == Format.RGB || colorFrame.format == Format.BGR) return copyRgbBitmap(colorFrame)
        if (colorFrame.format == Format.MJPG) {
            val bytes = ByteArray(colorFrame.dataSize)
            if (colorFrame.getData(bytes) <= 0) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
        }
        val conversion = when (colorFrame.format) {
            Format.YUYV, Format.YUY2 -> ConvertFormat.FORMAT_YUYV_TO_RGB
            Format.UYVY -> ConvertFormat.FORMAT_UYVY_TO_RGB
            Format.NV12 -> ConvertFormat.FORMAT_NV12_TO_RGB
            Format.NV21 -> ConvertFormat.FORMAT_NV21_TO_RGB
            Format.I420 -> ConvertFormat.FORMAT_I420_TO_RGB
            Format.MJPG -> ConvertFormat.FORMAT_MJPEG_TO_RGB
            else -> {
                publishError("当前 Orbbec 彩色格式 ${colorFrame.format} 暂不支持")
                return null
            }
        }
        converter?.setFormatType(conversion) ?: return null
        val processed = converter?.process(colorFrame) ?: return null
        val converted = processed.`as`<Frame>(FrameType.COLOR)
        try {
            return copyRgbBitmap(converted as com.orbbec.obsensor.VideoFrame)
        } finally {
            converted.close()
        }
    }

    /** 按 SDK 声明的 RGB/BGR 格式读取通道，避免将红蓝互换后送入病灶颜色分析。 */
    private fun copyRgbBitmap(frame: com.orbbec.obsensor.VideoFrame): Bitmap? {
            val width = frame.width
            val height = frame.height
            require(frame.format == Format.RGB || frame.format == Format.BGR) { "不支持的转换结果：${frame.format}" }
            val data = ByteArray(frame.dataSize)
            if (frame.getData(data) < width * height * 3) return null
            val pixels = IntArray(width * height)
            val bgr = frame.format == Format.BGR
            for (index in pixels.indices) {
                val offset = index * 3
                val red = data[offset + if (bgr) 2 else 0].toInt() and 0xff
                val green = data[offset + 1].toInt() and 0xff
                val blue = data[offset + if (bgr) 0 else 2].toInt() and 0xff
                pixels[index] = (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun publishError(message: String) {
        mutableState.value = mutableState.value.copy(message = message, error = message, frameAtElapsedMs = 0L)
    }

    /** 只停止流而保留 SDK 上下文，最终退出采集页时再彻底释放。 */
    @Synchronized
    private fun stopPipeline() {
        runCatching { pipeline?.stop() }
        runCatching { pipeline?.close() }
        pipeline = null
        runCatching { converter?.close() }
        converter = null
    }

    /** 页面退出时依次释放数据流、设备和 SDK 上下文。 */
    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        stopPipeline()
        runCatching { device?.close() }
        device = null
        runCatching { obContext?.close() }
        obContext = null
        mutableBitmap.value = null
    }

    private companion object { const val PREVIEW_INTERVAL_MS = 100L }
}
