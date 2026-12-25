/** 使用用户提供的 MateSpec APK DEX 与原生库，在独立 ClassLoader 中适配 USB 光谱相机。 */
package com.example.vitiligo.presentation.banlan

import android.content.Context
import com.example.vitiligo.algorithms.*
import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.util.Log
import dalvik.system.DexClassLoader
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Method
import java.util.Locale

/** 枚举名与 SDK 的 PreviewStreamMode 一致。 */
internal enum class MateSpecMode { Raw, Rgb, Msi }

internal data class MateSpecBand(val index: Int, val wavelength: Float?) {
    val label: String get() = wavelength?.let { "${it.toString().removeSuffix(".0")} nm" } ?: "波段 ${index + 1}"
}

/** 当前 SDK 可调节的曝光档位与整数增益范围。 */
internal data class MateSpecControls(
    val exposureLabels: List<String>,
    val selectedExposure: Int,
    val exposureKnown: Boolean,
    val exposureSupported: Boolean,
    val gain: Int,
    val gainMin: Int,
    val gainMax: Int,
    val gainStep: Int,
    val gainSupported: Boolean,
    val ledSupported: Boolean,
    val ledEnabled: Boolean,
)

/** 一次连接会话：保留 USB FD，负责 SDK 生命周期、预览、控制和光谱数据落盘。 */
internal class MateSpecRuntime(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private val calibrationFile = File(app.filesDir, "matespec/calibration.bin").apply { parentFile?.mkdirs() }
    // 同一进程内的 JNI 库与类加载器绑定，重连时不能再创建第二个加载器。
    private companion object {
        var sdkLoader: DexClassLoader? = null
    }

    private val cameraLoader by lazy {
        synchronized(Companion) {
            sdkLoader ?: loadSdkClassLoader().also { sdkLoader = it }
        }
    }
    private var camera: Any? = null
    private var processor: Any? = null
    private var usbConnection: UsbDeviceConnection? = null
    private var connectedDevice: UsbDevice? = null
    private var previewMode = MateSpecMode.Msi

    /** 载入原 APK 中 DEX；写入应用私有目录后设为只读再交给 Android 动态代码加载器。 */
    private fun loadSdkClassLoader(): DexClassLoader {
        val dexDir = File(app.filesDir, "matespec/dex").apply { mkdirs() }
        val dexNames = app.assets.list("matespec/dex")?.filter { it.matches(Regex("classes(\\d*)?\\.dex")) }
            ?.sortedBy { it.removePrefix("classes").removeSuffix(".dex").toIntOrNull() ?: 1 }
            .orEmpty()
        check(dexNames.isNotEmpty()) { "应用中没有 MateSpec SDK DEX，请重新构建斑斓光谱相机版本。" }
        val dexFiles = dexNames.map { name ->
            val target = File(dexDir, name)
            if (!target.isFile || target.length() == 0L) {
                target.delete()
                app.assets.open("matespec/dex/$name").use { input -> target.outputStream().use { output -> input.copyTo(output) } }
            }
            check(target.setReadOnly() || !target.canWrite()) { "无法保护 MateSpec SDK 文件。" }
            target
        }
        val optimized = File(app.codeCacheDir, "matespec-0.1.0").apply { mkdirs() }
        // extractNativeLibs=false 时 .so 留在 APK 中，nativeLibraryDir 可能为空目录。
        val info = app.applicationInfo
        val libraryPath = buildList {
            add(info.nativeLibraryDir)
            add("${info.sourceDir}!/lib/arm64-v8a")
            info.splitSourceDirs?.forEach { add("$it!/lib/arm64-v8a") }
        }.joinToString(File.pathSeparator)
        val loader = DexClassLoader(dexFiles.joinToString(File.pathSeparator) { it.absolutePath },
            optimized.absolutePath, libraryPath, app.classLoader)
        // SDK 初始化会捕获加载异常。先取出原始原因，防止后续 JNI 调用掩盖错误。
        val bridge = Class.forName("com.nbl.matespecthumb.sdk.internal.NativeSdk", true, loader)
        val loadError = bridge.getDeclaredField("loadError").apply { isAccessible = true }.get(null)
        check(loadError == null) { "MateSpec 原生库加载失败：$loadError" }
        Log.i("BanlanMateSpec", "SDK native libraries loaded")
        return loader
    }

    /** 打开获准的 USB 设备并调用 MateSpec SDK 建立 UVC 相机连接与 MSI 预览。 */
    @Synchronized
    fun connect(device: UsbDevice, connection: UsbDeviceConnection) {
        disconnectSdk()
        usbConnection = connection
        connectedDevice = device
        check(connection.fileDescriptor >= 0) { "USB 设备没有提供有效文件描述符，请重新授权后再试。" }
        val sdkClass = cameraLoader.loadClass("com.nbl.matespecthumb.sdk.camera.NativeThumbCamera")
        // SDK DEX 由独立 DexClassLoader 加载；其实现类不属于本模块运行时包，
        // 因此即使构造器可见，也必须显式开放反射访问。
        val sdkCamera = sdkClass.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(app)
        camera = sdkCamera
        val path = device.deviceName
        val busAddress = Regex("/([0-9]{3})/([0-9]{3})$").find(path)
            ?: error("无法从 USB 设备路径读取总线号和设备地址：$path")
        val requestClass = cameraLoader.loadClass("com.nbl.matespecthumb.sdk.camera.CameraConnectionRequest")
        val request = requestClass.getDeclaredConstructor(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!,
            String::class.java, String::class.java).apply { isAccessible = true }.newInstance(
            device.vendorId, device.productId, connection.fileDescriptor,
            busAddress.groupValues[1].toInt(), busAddress.groupValues[2].toInt(),
            "/dev/bus/usb", calibrationFile.absolutePath)
        sdkCamera.callByToken("connect", request)
        Log.i("BanlanMateSpec", "USB connected, calibration bytes=${calibrationFile.length()}")
        val state = sdkCamera.stateText()
        check(!state.contains("Error", ignoreCase = true)) { "MateSpec 相机连接失败：$state" }
        setPreviewMode(MateSpecMode.Msi, restart = false)
        sdkCamera.callByToken("startStream", 15)
        val afterStart = sdkCamera.stateText()
        check(!afterStart.contains("Error", ignoreCase = true)) { "相机预览启动失败：$afterStart" }
        processor = cameraLoader.loadClass("com.nbl.matespecthumb.sdk.processing.NativeThumbSpectralProcessor")
            .getDeclaredConstructor(String::class.java)
            .apply { isAccessible = true }
            .newInstance(calibrationFile.absolutePath)
    }

    data class Frame(val bitmap: Bitmap, val histogram: LiveHistogram?, val counter: Long?)

    /** 读取 SDK 当前模式的最新预览帧并转换为 Compose 可显示的 Bitmap。 */
    @Synchronized
    fun readPreview(band: MateSpecBand?): Frame? {
        val sdkCamera = camera ?: return null
        val frame = when (previewMode) {
            MateSpecMode.Raw -> sdkCamera.callByToken("rawPreviewFrame")
            MateSpecMode.Rgb -> sdkCamera.callByToken("rgbPreviewFrame")
            MateSpecMode.Msi -> if (band == null) sdkCamera.callByToken("msiAtlasPreviewFrameScaled", 640)
                else sdkCamera.callByToken("bandPreviewFrameScaled", band.index, 640)
        }
        if (frame == null) return null
        val width = frame.callByToken("getWidth") as Int
        val height = frame.callByToken("getHeight") as Int
        val pixels = frame.callByToken("getPixels") as? IntArray ?: return null
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val histogram = if (previewMode == MateSpecMode.Msi) LiveHistogram.measure(pixels, width * height) else null
        val count = if (histogram != null) runCatching {
            sdkCamera.callByToken("framePerfStats")?.callByToken("getFrameCount") as? Long
        }.getOrNull() else null
        return Frame(Bitmap.createBitmap(pixels, 0, width, width, height, Bitmap.Config.ARGB_8888), histogram, count)
    }

    /** 标定随首帧异步写入。只列出当前相机确实返回的波段。 */
    @Synchronized
    fun bands(): List<MateSpecBand> {
        val rows = processor?.callByToken("bandMetadata") as? List<*> ?: return emptyList()
        return rows.filterNotNull().map { row ->
            MateSpecBand(row.callByToken("getIndex") as Int, row.callByToken("getWavelengthNm") as? Float)
        }
    }

    /** 读取 SDK 报告的曝光、增益及补光控制能力。 */
    @Synchronized
    fun controls(): MateSpecControls {
        val sdkCamera = requireNotNull(camera) { "请先连接相机。" }
        val holder = sdkCamera.callByToken("getControls") ?: error("SDK 未返回控制状态。")
        val controls = holder.callByToken("getValue") ?: error("SDK 控制状态为空。")
        val exposure = controls.callByToken("getExposure") ?: error("相机未提供曝光状态。")
        val levels = (exposure.callByToken("getAvailableLevels") as? List<*>)
            .orEmpty().filterNotNull()
        val labels = levels.mapNotNull { it.callByToken("getLabelMs")?.toString() }
        val current = exposure.callByToken("getCurrentLevel")
        val currentLabel = current?.callByToken("getLabelMs")?.toString()
        val gain = controls.callByToken("getGain")
        val led = controls.callByToken("getLed")
        fun intValue(value: Any?, methodName: String, fallback: Int) =
            (value?.callByToken(methodName) as? Int) ?: fallback
        return MateSpecControls(
            exposureLabels = labels,
            exposureSupported = exposure.callByToken("getSupported") == true,
            exposureKnown = currentLabel != null && currentLabel in labels,
            selectedExposure = labels.indexOfFirst { it == currentLabel }.coerceAtLeast(0),
            gain = intValue(gain, "getCurrent", 0), gainMin = intValue(gain, "getMin", 0),
            gainMax = intValue(gain, "getMax", 100), gainStep = intValue(gain, "getStep", 1).coerceAtLeast(1),
            gainSupported = gain?.callByToken("getSupported") as? Boolean ?: false,
            ledSupported = led?.callByToken("getSupported") as? Boolean ?: false,
            ledEnabled = intValue(led, "getCurrent", 0) != 0,
        )
    }

    /** 启动新模式成功后才更新状态，失败时尝试恢复原来的流。 */
    @Synchronized
    fun setPreviewMode(mode: MateSpecMode, restart: Boolean = true) {
        val sdkCamera = requireNotNull(camera) { "请先连接相机。" }
        if (previewMode == mode && restart) return
        val modeClass = cameraLoader.loadClass("com.nbl.matespecthumb.sdk.camera.PreviewStreamMode")
        fun select(target: MateSpecMode) {
            val value = modeClass.enumConstants.orEmpty().single { (it as Enum<*>).name == target.name }
            sdkCamera.callByToken("setPreviewStreamMode", value)
            if (restart) sdkCamera.callByToken("startStream", 15)
        }
        if (restart) sdkCamera.callByToken("stopStream")
        try {
            select(mode)
            previewMode = mode
        } catch (error: Throwable) {
            if (restart) runCatching { select(previewMode) }.onFailure { error.addSuppressed(it) }
            throw error
        }
    }

    /** 将曝光设置为 SDK 提供的档位之一。 */
    @Synchronized
    fun setExposure(index: Int) {
        val values = controls()
        val level = cameraLoader.loadClass("com.nbl.matespecthumb.sdk.camera.ExposureLevel")
            .enumConstants.orEmpty()
        val requestedLabel = values.exposureLabels.getOrNull(index) ?: error("曝光档位不存在。")
        val selected = level.firstOrNull { it?.callByToken("getLabelMs")?.toString() == requestedLabel }
            ?: error("MateSpec SDK 返回了无法识别的曝光档位。")
        requireNotNull(camera).callByToken("setExposure", selected)
    }

    /** 设置设备支持范围内的增益值。 */
    @Synchronized
    fun setGain(value: Int) {
        val limits = controls()
        requireNotNull(camera).callByToken("setGain", value.coerceIn(limits.gainMin, limits.gainMax))
    }

    /** 切换 SDK 支持的设备 LED 补光。 */
    @Synchronized
    fun setLed(enabled: Boolean) {
        require(controls().ledSupported) { "这台相机不支持 LED 补光控制。" }
        requireNotNull(camera).callByToken("setLedEnabled", enabled)
    }

    private fun opticalSettings() = controls().optics()

    /** 设备序列号只参与本地摘要。若厂商未提供序列号，仍需校准文件摘要和白板复验。 */
    private fun deviceKey(): String? {
        val device = connectedDevice ?: return null
        if (!calibrationFile.isFile || calibrationFile.length() <= 0) return null
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val serial = runCatching { device.serialNumber }.getOrNull().orEmpty()
        digest.update("${device.vendorId}/${device.productId}/$serial/".toByteArray())
        return digest.digest(calibrationFile.readBytes()).joinToString("") { "%02x".format(it) }
    }

    private val references = CalibrationStore(File(app.noBackupFilesDir, "spectral-reference"))

    @Synchronized
    fun storedReference(): WhiteCalibration? = deviceKey()?.let { references.load(it, System.currentTimeMillis()) }

    @Synchronized
    fun finishReference(dark: SpectralReference): Pair<VerifiedCalibration, Boolean> {
        val profile = SpectralMetrics.calibrate(dark, captureReference(white = true))
        val key = deviceKey()
        val saved = key != null && runCatching { references.save(key, profile) }.isSuccess
        return VerifiedCalibration(key, profile, System.currentTimeMillis()) to saved
    }

    @Synchronized
    fun checkWhite(profile: WhiteCalibration): VerifiedCalibration {
        val key = deviceKey()
        require(key != null && storedReference() == profile) { "设备或参考已改变，请重做校准。" }
        val white = captureReference(white = true)
        val now = System.currentTimeMillis()
        CalibrationPolicy.verify(profile, white, now)
        return VerifiedCalibration(key, profile, now)
    }

    /** 仅恢复设备确实支持的参数，复验前不应用校准系数。 */
    @Synchronized
    fun restoreParameters(settings: OpticalSettings) {
        val state = controls()
        val index = state.exposureLabels.indexOf(settings.exposureMs)
        require(index >= 0 && (settings.gain == null || state.gainSupported && settings.gain in state.gainMin..state.gainMax) &&
            (settings.led == null || state.ledSupported)) { "设备参数不兼容，请重新校准。" }
        if (state.optics().exposureMs != settings.exposureMs) setExposure(index)
        if (settings.gain != null && state.gain != settings.gain) setGain(settings.gain)
        if (settings.led != null && state.ledEnabled != settings.led) setLed(settings.led)
    }

    @Synchronized
    fun validReference(ref: VerifiedCalibration): Boolean =
        ref.matches(deviceKey(), opticalSettings(), System.currentTimeMillis())

    /** 参考帧只在私有临时目录中解码，保留每波段统计，不计入用户的拍摄历史。 */
    @Synchronized
    fun captureReference(white: Boolean = false): SpectralReference {
        val settings = opticalSettings()
        val folder = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "msi-ref-").toFile()
        try {
            writeCapture(folder)
            if (white) require((RawClipping.read(folder)?.fraction ?: 0.0) < .01) {
                "白板 RAW 满码像素过多，请降低曝光后重做黑白校准。"
            }
            check(settings == opticalSettings()) { "曝光或增益发生了变化，请固定参数后重拍。" }
            return SpectralMetrics.reference(SpectralCube.open(folder), settings, System.currentTimeMillis())
        } finally { folder.deleteRecursively() }
    }

    /** 原始文件先落盘，质量评价失败也保留数据供用户导出。 */
    @Synchronized
    fun saveCapture(reference: VerifiedCalibration?, wood: Boolean): Pair<File, Boolean> {
        val settings = runCatching { opticalSettings() }.getOrNull()
        if (wood) check(settings != null && settings.led != true) { "请确认相机补光已关闭，再做伍德灯拍摄。" }
        val calibration = reference.takeUnless { wood }
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(java.util.Date())
        val folder = File(app.filesDir, "spectral-captures/$stamp").apply { check(mkdirs()) }
        writeCapture(folder, wood)
        val stable = settings?.takeIf { runCatching { opticalSettings() }.getOrNull() == it }
        val report = runCatching { SpectralReport.create(folder, stable, calibration?.takeIf {
            it.matches(deviceKey(), stable, System.currentTimeMillis())
        }?.profile, calibration?.checked) }
            .onFailure { Log.w("BanlanMateSpec", "无法生成质量报告", it) }
        if (wood) runCatching {
            val algorithm = (app as com.example.vitiligo.VitiligoApplication).algorithms.woodLamp
            WoodStore.generate(folder, SpectralCube.open(folder), algorithm, stable != null)
        }.onFailure { Log.w("BanlanMateSpec", "伍德灯分割失败，已保留原图", it) }
        return folder to (report.getOrNull()?.calibration != null)
    }

    /** 光谱参考与正式采集共用 SDK 存储流程。 */
    private fun writeCapture(directory: File, wood: Boolean = false) {
        check(previewMode == MateSpecMode.Msi) { "请切换到 MSI 光谱模式后再保存。" }
        val activeProcessor = requireNotNull(processor) { "光谱处理器尚未就绪。" }
        val device = requireNotNull(connectedDevice)
        val stamp = directory.name
        val optionsClass = cameraLoader.loadClass("com.nbl.matespecthumb.sdk.processing.CaptureSaveOptions")
        val options = optionsClass.getDeclaredConstructor(Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)
            .apply { isAccessible = true }.newInstance(true, true, false, false)
        val saveResult = activeProcessor.callByToken("saveCurrentCapture", directory, "matespec-$stamp", options)
        check(saveResult !is Throwable) { "SDK 保存光谱数据失败：${(saveResult as Throwable).message}" }
        val bands = runCatching { activeProcessor.callByToken("bandMetadata")?.toString() }.getOrNull()
        val outputFiles = directory.listFiles().orEmpty().filter { it.isFile }.map { it.name }
        check(outputFiles.isNotEmpty()) { "SDK 没有生成光谱数据文件。" }
        val metadata = JSONObject()
            .put("capturedAtEpochMs", System.currentTimeMillis())
            .put("source", "MateSpecThumb SDK")
            .put("sdkVersion", "0.1.0")
            .put("vendorId", device.vendorId)
            .put("productId", device.productId)
            .put("deviceName", device.productName ?: device.deviceName)
            .put("saveRaw", true)
            .put("saveEnvi", true)
            .put("previewMode", previewMode.name)
            .put("illumination", if (wood) "WOOD_LAMP" else "STANDARD")
            .put("illuminationSource", "USER_SELECTED")
            .put("calibrationBytes", calibrationFile.length())
            .put("bandMetadata", bands)
        // 逐项保存设备索引和纳米波长，避免依赖厂商对象的日志文本或假定波段顺序。
        runCatching { this.bands() }.getOrNull()?.let { rows ->
            metadata.put("spectralBandsNm", org.json.JSONArray().apply {
                rows.forEach { row ->
                    put(JSONObject().put("index", row.index)
                        .put("nm", row.wavelength?.takeIf { it.isFinite() && it > 0 }))
                }
            })
        }
        metadata
            .put("files", org.json.JSONArray(outputFiles))
        File(directory, "capture-metadata.json").writeText(metadata.toString(2))
    }

    /** 停流、断开相机并释放 USB 文件描述符。 */
    @Synchronized
    override fun close() {
        disconnectSdk()
        runCatching { usbConnection?.close() }
        usbConnection = null
        connectedDevice = null
    }

    /** 释放 SDK 内的流、处理器和相机对象，但保留 USB 连接供重新连接调用。 */
    private fun disconnectSdk() {
        runCatching { camera?.callByToken("stopStream") }
        runCatching { camera?.callByToken("disconnect") }
        runCatching { processor?.callByToken("close") }
        camera = null
        processor = null
    }

    /** 通过 DEX 中稳定可检索的语义标识定位 SDK 的混淆 JVM 方法名。 */
    private fun Any.callByToken(token: String, vararg args: Any?): Any? {
        val method = findTokenMethod(javaClass, token, args)
        method.isAccessible = true
        val result = try { method.invoke(this, *args) } catch (error: java.lang.reflect.InvocationTargetException) {
            throw (error.targetException ?: error)
        }
        if (result?.javaClass?.name == "kotlin.Result\$Failure") {
            val errorField = result.javaClass.getDeclaredField("exception").apply { isAccessible = true }
            throw (errorField.get(result) as? Throwable ?: IllegalStateException(result.toString()))
        }
        return result
    }

    /** 读取相机 StateFlow 中当前状态，兼容 SDK 的 Kotlin Flow 类型。 */
    private fun Any.stateText(): String {
        val flow = callByToken("getState") ?: return "相机状态未知"
        return (flow.callByToken("getValue") ?: "相机状态未知").toString()
    }

    /** 按原方法参数个数和 SDK 类型名定位混淆后的唯一方法。 */
    private fun findTokenMethod(type: Class<*>, token: String, args: Array<out Any?>): Method {
        val candidates = type.methods.filter { method ->
            method.name.contains(token, ignoreCase = true) && method.parameterTypes.size == args.size &&
                method.parameterTypes.indices.all { index ->
                    val argument = args[index] ?: return@all !method.parameterTypes[index].isPrimitive
                    val expected = method.parameterTypes[index]
                    when (expected) {
                        Int::class.javaPrimitiveType -> argument is Int
                        Boolean::class.javaPrimitiveType -> argument is Boolean
                        else -> expected.isAssignableFrom(argument.javaClass)
                    }
                }
        }
        return candidates.singleOrNull() ?: error("MateSpec SDK 接口不匹配：${type.simpleName}.$token (${args.size})")
    }
}
