/** 斑斓内的 MateSpec USB 光谱相机页面：授权、三模式预览、相机控制与本机 RAW/ENVI 保存。 */
package com.example.vitiligo.presentation.banlan

import com.example.vitiligo.domain.model.CaptureRecord
import com.example.vitiligo.domain.model.Lesion
import android.app.PendingIntent
import java.util.concurrent.atomic.AtomicBoolean
import com.example.vitiligo.algorithms.SpectralReference
import com.example.vitiligo.algorithms.WhiteCalibration
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.vitiligo.presentation.components.AppGlyph
import com.example.vitiligo.presentation.components.Glyph
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private enum class CameraPanel { Help, Device, Display, Bands, Records, Details, Spots, Reference }

private const val MATESPEC_USB_PERMISSION = "com.example.vitiligo.MATESPEC_USB_PERMISSION"

/** 反射异常外层经常没有消息，显示具体失败阶段和底层错误。 */
private fun Throwable.cameraMessage(action: String): String {
    val cause = (this as? java.lang.reflect.InvocationTargetException)?.targetException ?: this
    Log.e("BanlanMateSpec", action, cause)
    return "${action}失败 · ${cause.javaClass.simpleName}：${cause.message.orEmpty()}"
}

/** 为 USB 光谱相机提供独立的设备会话与光谱文件保存入口。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MateSpecCameraPage(
    onBack: () -> Unit, spots: List<Lesion>, records: List<CaptureRecord>,
    spotId: String? = null, phone: CaptureRecord? = null, onPhone: (() -> Unit)? = null,
    onSpot: ((String) -> Unit)? = null, onLinked: (String, String) -> Unit,
    attachedId: Int? = null, consumeAttach: () -> Unit = {},
) {
    val spot = spots.find { it.id == spotId }
    var professional by rememberSaveable { mutableStateOf(spotId == null) }
    var review by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val usbManager = remember(context) { context.getSystemService(Context.USB_SERVICE) as UsbManager }
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf(emptyList<UsbDevice>()) }
    var selectedDeviceId by remember { mutableIntStateOf(-1) }
    var runtime by remember { mutableStateOf<MateSpecRuntime?>(null) }
    var calibration by remember(runtime) { mutableStateOf<VerifiedCalibration?>(null) }
    var stored by remember(runtime) { mutableStateOf<WhiteCalibration?>(null) }
    var verifying by remember(runtime) { mutableStateOf(false) }
    var tuning by remember(runtime) { mutableStateOf<AtomicBoolean?>(null) }
    var calibrating by remember(runtime) { mutableStateOf(false) }
    var dark by remember(runtime) { mutableStateOf<SpectralReference?>(null) }
    var panel by remember { mutableStateOf<CameraPanel?>(null) }
    var expanded by remember(runtime) { mutableStateOf(false) }
    var horizontal by rememberSaveable { mutableStateOf(false) }
    var vertical by rememberSaveable { mutableStateOf(false) }
    var wood by remember(runtime) { mutableStateOf(false) }
    var explainWood by remember(runtime) { mutableStateOf(false) }
    var mode by remember(runtime) { mutableStateOf(MateSpecMode.Msi) }
    var band by remember(runtime) { mutableStateOf<MateSpecBand?>(null) }
    var attemptedAutoBand by remember(runtime) { mutableStateOf(false) }
    var previewError by remember(runtime, mode, band) { mutableStateOf<String?>(null) }
    var preview by remember(runtime, mode, band) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var histogram by remember(runtime, mode, band) { mutableStateOf<LiveHistogram?>(null) }
    var controls by remember { mutableStateOf<MateSpecControls?>(null) }
    var connectedId by remember { mutableIntStateOf(-1) }
    var permissionAnswer by remember { mutableStateOf<Pair<UsbDevice, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val captures = context.spectralRoot
    val export = rememberSpectrumExport({ busy = it }, { message = it })
    /** USB 拔出、主动断开和离开页面都要清空同一组会话状态。 */
    fun disconnect() {
        tuning?.set(false)
        runtime?.close()
        runtime = null
        connectedId = -1
        controls = null
        panel = null
    }

    // 切到其他应用时交还 USB，等待正在保存的文件写完后再断开。
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var stopped by remember { mutableStateOf(false) }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) stopped = true
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) stopped = false
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(stopped, busy, runtime) {
        if (stopped) tuning?.set(false)
        if (stopped && !busy && runtime != null) {
            disconnect()
            message = "已释放相机。重新连接后请重新校准。"
        }
    }

    fun refreshDevices() {
        devices = usbManager.deviceList.values.sortedByDescending { it.vendorId == 0x048e && it.productId == 0xa333 }
        if (devices.none { it.deviceId == selectedDeviceId }) selectedDeviceId = devices.firstOrNull()?.deviceId ?: -1
        if (connectedId >= 0 && devices.none { it.deviceId == connectedId }) {
            disconnect()
            message = "USB 相机已断开。"
        }
    }

    /** 所有设置都在后台串行执行，避免设备拔出后把旧会话的结果写回页面。 */
    fun <T> cameraAction(
        action: String, work: suspend MateSpecRuntime.() -> T, onSuccess: (T) -> Unit,
    ) {
        val active = runtime ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { active.work() }
                if (runtime === active) onSuccess(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (runtime === active) message = error.cameraMessage(action)
            } finally {
                tuning = null
                busy = false
            }
        }
    }

    fun adjust(setting: String, change: MateSpecRuntime.() -> Unit) {
        val previous = calibration
        calibration = null
        cameraAction("调整$setting", {
            change()
            this.controls()
        }) {
            controls = it
            message = if (previous != null) "参数已变更，请重新校准" else ""
        }
    }

    fun switchMode(target: MateSpecMode, simplify: Boolean = false) {
        if (busy) return
        calibration = null
        message = "正在切换预览…"
        cameraAction("切换预览", { setPreviewMode(target) }) {
            band = null
            mode = target
            if (simplify) professional = false
            message = ""
        }
    }

    fun connectAuthorized(device: UsbDevice) {
        if (busy || runtime != null) return
        busy = true
        scope.launch {
            message = "正在连接 ${device.productName ?: "USB 相机"}…"
            var pending: MateSpecRuntime? = null
            try {
                val newRuntime = MateSpecRuntime(context)
                pending = newRuntime
                val initialControls = withContext(Dispatchers.IO) {
                    val connection = usbManager.openDevice(device) ?: error("Android 无法打开 USB 设备，请重新授权后再试。")
                    newRuntime.connect(device, connection)
                    newRuntime.controls()
                }
                // 只有完整初始化后才把连接交给页面，失败或取消时由 finally 释放。
                runtime = newRuntime
                pending = null
                connectedId = device.deviceId
                controls = initialControls
                message = ""
                refreshDevices()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                message = error.cameraMessage("连接相机")
            } finally {
                pending?.close()
                busy = false
            }
        }
    }

    /** 设备列表会在页面打开、USB 插拔及权限回调时刷新。 */
    LaunchedEffect(Unit) { refreshDevices() }

    /** 监听本页面的 USB 授权和插拔广播；只接收应用自己的授权 action。 */
    DisposableEffect(context, usbManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    MATESPEC_USB_PERMISSION -> {
                        val device = if (Build.VERSION.SDK_INT >= 33)
                            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                        else @Suppress("DEPRECATION") intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
                        if (device != null) permissionAnswer = device to intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    }
                    UsbManager.ACTION_USB_DEVICE_ATTACHED, UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        message = ""
                        refreshDevices()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(MATESPEC_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") context.registerReceiver(receiver, filter)
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
            disconnect()
        }
    }

    /** Android 的 USB 授权回调返回后才打开设备文件描述符并调用 SDK。 */
    LaunchedEffect(permissionAnswer) {
        val answer = permissionAnswer ?: return@LaunchedEffect
        permissionAnswer = null
        if (answer.second && usbManager.hasPermission(answer.first) && devices.any { it.deviceId == answer.first.deviceId })
            connectAuthorized(answer.first) else message = "没有获得 USB 权限。请重新选择设备并允许连接。"
    }

    // 等首帧加载厂商标定后再匹配缓存。重连只提示验证，不静默套用上次系数。
    LaunchedEffect(runtime, mode, preview != null, busy, review, calibration, calibrating) {
        val active = runtime ?: return@LaunchedEffect
        if (mode != MateSpecMode.Msi || preview == null || busy || review != null || calibrating) return@LaunchedEffect
        while (runtime === active && !busy) {
            val verified = calibration
            val (state, cached, valid) = withContext(Dispatchers.IO) {
                Triple(runCatching { active.controls() }.getOrNull(),
                    runCatching { active.storedReference() }.getOrNull(),
                    verified == null || runCatching { active.validReference(verified) }.getOrDefault(false))
            }
            if (runtime !== active || busy) break
            if (state != null) controls = state
            stored = cached
            if (!valid) {
                calibration = null
                message = "校准已失效，请验证白板或重做校准"
            }
            delay(3000)
        }
    }

    /** 保留读取失败信息供真机排查，收到下一张有效帧时自动恢复。 */
    LaunchedEffect(runtime, mode, band, review) {
        if (review != null) return@LaunchedEffect
        val active = runtime ?: return@LaunchedEffect
        val requestedBand = band
        val requestedMode = mode
        var emptyFrames = 0
        while (runtime === active) {
            try {
                val next = withContext(Dispatchers.IO) { active.readPreview(requestedBand) }
                if (next != null && runtime === active) {
                    if (preview == null) Log.i("BanlanMateSpec", "$requestedMode first frame ${next.bitmap.width}x${next.bitmap.height}")
                    // 简洁模式在标定就绪时选中间波段，避免用多图拼盘给皮肤取景。
                    if (!professional && !attemptedAutoBand && requestedBand == null && requestedMode == MateSpecMode.Msi) {
                        attemptedAutoBand = true
                        val choices = withContext(Dispatchers.IO) { runCatching { active.bands() }.getOrNull() }
                        if (!choices.isNullOrEmpty()) band = choices[choices.size / 2]
                    }
                    preview = next.bitmap
                    histogram = next.histogram
                    emptyFrames = 0
                    previewError = null
                } else if (++emptyFrames >= 32) {
                    preview = null
                    previewError = "暂时没有画面，请检查连接或切换预览模式"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (runtime === active && previewError == null) {
                    preview = null
                    previewError = error.cameraMessage("读取预览")
                }
            }
            delay(125)
        }
    }

    val selected = devices.firstOrNull { it.deviceId == selectedDeviceId }
    val active = runtime
    val values = controls
    val connected = active != null && values != null
    val supported = "arm64-v8a" in Build.SUPPORTED_ABIS
    val sheet = panel

    fun openUsb(device: UsbDevice) {
        panel = null
        if (usbManager.hasPermission(device)) {
            connectAuthorized(device)
            return
        }
        val intent = Intent(MATESPEC_USB_PERMISSION).setPackage(context.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        try {
            usbManager.requestPermission(device, PendingIntent.getBroadcast(context, device.deviceId, intent, flags))
            message = "请在系统弹窗中允许访问 USB 相机"
        } catch (error: Exception) {
            message = error.cameraMessage("申请 USB 权限")
        }
    }

    var permissionDevice by rememberSaveable { mutableStateOf<Int?>(null) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val device = devices.firstOrNull { it.deviceId == permissionDevice }
        permissionDevice = null
        if (granted && device != null) openUsb(device)
        else message = "未获得相机权限或相机已拔出，请重新连接。"
    }
    fun requestConnection(device: UsbDevice) {
        if (permissionDevice != null || busy || runtime != null) return
        val video = device.deviceClass == android.hardware.usb.UsbConstants.USB_CLASS_VIDEO ||
            (0 until device.interfaceCount).any { device.getInterface(it).interfaceClass == android.hardware.usb.UsbConstants.USB_CLASS_VIDEO }
        if (video && Build.VERSION.SDK_INT >= 28 && context.checkSelfPermission(android.Manifest.permission.CAMERA) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            permissionDevice = device.deviceId
            cameraPermission.launch(android.Manifest.permission.CAMERA)
        } else openUsb(device)
    }

    // 仅在系统把接入事件交给斑斓后自动请求连接，不重复询问已授权的设备。
    LaunchedEffect(attachedId, busy) {
        val id = attachedId ?: return@LaunchedEffect
        if (busy) return@LaunchedEffect
        refreshDevices()
        val device = devices.firstOrNull { it.deviceId == id }
        consumeAttach()
        if (supported && device != null && review == null && runtime == null) {
            selectedDeviceId = id
            requestConnection(device)
        }
    }

    fun endCalibration() {
        verifying = false
        calibrating = false
        dark = null
        message = ""
    }

    fun collectReference() {
        val first = dark
        message = ""
        if (verifying) {
            val original = stored ?: return
            if (controls?.optics() != original.white.settings) {
                cameraAction("恢复参数", {
                    restoreParameters(original.white.settings)
                    delay(600)
                    this.controls()
                }) {
                    controls = it
                    message = if (it.optics() == original.white.settings) "参数已恢复，请拍白板。" else "参数不匹配，请重新校准。"
                }
            } else {
                cameraAction("白板验证", { checkWhite(original) }) {
                    calibration = it
                    endCalibration()
                    message = "白板验证通过，已沿用原校准"
                }
            }
        } else if (first == null) {
            cameraAction("采集暗场", { captureReference() }) { dark = it }
        } else {
            cameraAction("采集白板", { finishReference(first) }) { (verified, persisted) ->
                calibration = verified
                endCalibration()
                stored = verified.profile.takeIf { persisted }
                message = if (persisted) "已保存校准，重连后可验证白板" else "校准仅本次有效，无法保存设备参考"
            }
        }
    }

    fun startCalibration(quick: Boolean) {
        calibration = null
        dark = null
        message = ""
        verifying = quick
        calibrating = true
    }

    fun autoAdjust() {
        val run = AtomicBoolean(true)
        val selectedBand = band
        tuning = run
        message = ""
        // 一次只改变一档，等待相机输出新帧。第一次实际调参才解除校准。
        cameraAction("自动调参", {
            autoExposure(selectedBand, run) {
                withContext(Dispatchers.Main) { calibration = null }
            }
        }) { (state, result) ->
            controls = state
            message = result
        }
    }

    // 伍德灯由用户在外部操作，相机只采集可见信号。切换时丢弃普通光参考。
    fun enterWood() {
        explainWood = false
        calibration = null
        cameraAction("准备伍德灯", {
            val state = controls()
            if (state.ledSupported && state.ledEnabled) { setLed(false); delay(500) }
            val result = controls()
            check(!result.ledEnabled) { "无法关闭相机补光，请检查设备。" }
            val blue = runCatching { bands().filter { it.wavelength != null }
                .minByOrNull { kotlin.math.abs(it.wavelength!! - 480f) } }.getOrNull()
            result to blue
        }) { (state, blue) ->
            controls = state
            attemptedAutoBand = true
            band = blue
            wood = true
            message = ""
        }
    }

    fun save() {
        if (busy || calibrating || preview == null || mode != MateSpecMode.Msi) return
        val profile = calibration
        message = "正在保存并评价光谱…"
        cameraAction("保存光谱数据", { saveCapture(profile, wood) }) { (directory, matched) ->
            if (!matched) calibration = null
            message = ""
            panel = null
            expanded = false
            review = directory.name
        }
    }

    val reviewing = review
    if (reviewing != null) {
        SpectrumReview(captures.spectralFolder(reviewing), spots, spotId, phone,
            onClose = { review = null; message = "已留在采集记录，暂未关联" },
            onLinked = { id, capture ->
                review = null
                onLinked(id, capture)
            })
        return
    }
    if (explainWood) AlertDialog(onDismissRequest = { explainWood = false },
        title = { Text("使用外置伍德灯") },
        text = { Text("请按灯具说明和专业人员指导做好眼部防护，不要直视紫外光。相机不会控制灯具。\n\n请在暗室拍摄，确认相机补光关闭。让周围可比皮肤占画面一半以上，避开护肤品残留、衣物纤维和反光。\n\n自动轮廓仅标记蓝光增强区，不能诊断或排除白癜风。") },
        confirmButton = { TextButton({ enterWood() }, enabled = !busy) { Text("开启伍德灯模式") } },
        dismissButton = { TextButton({ explainWood = false }) { Text("取消") } })
    BackHandler(enabled = expanded || busy || calibrating) {
        if (!busy && expanded) expanded = false else if (!busy) endCalibration()
    }
    BanlanCameraTheme {
        Surface(Modifier.fillMaxSize()) {
            Column {
                if (!expanded) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (calibrating) endCalibration() else onBack() }, enabled = !busy) {
                            AppGlyph(Glyph.BACK, Modifier.semantics { contentDescription = "返回" })
                        }
                        Column(Modifier.weight(1f).clickable(enabled = onSpot != null && !busy) {
                            panel = CameraPanel.Spots
                        }.padding(vertical = 5.dp)) {
                            Text((spot?.note ?: "光谱设备管理") + if (onSpot != null) "  ▾" else "", style = MaterialTheme.typography.titleMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (wood) "伍德灯 · ${spot?.bodySite ?: "外置光源"}" else spot?.let { it.bodySite + if (phone != null) " · 补拍光谱" else " · 光谱拍摄" } ?: "MateSpec Thumb",
                                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (connected) TextButton(enabled = !busy, onClick = { panel = CameraPanel.Device }) {
                            Box(Modifier.size(8.dp).background(BanlanMint, CircleShape))
                            Spacer(Modifier.width(7.dp))
                            Text("已连接  ▾")
                        }
                        TextButton(enabled = !busy, onClick = { panel = CameraPanel.Help }) { Text("帮助") }
                    }
                    if (spotId != null && !calibrating) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f)) {
                            if (onPhone != null) CameraSourceTabs(true, !busy, onPhone)
                            else TextButton(onClick = { panel = CameraPanel.Reference }, enabled = !busy) {
                                if (phone != null) BanlanRecordThumbnail(phone, Modifier.size(40.dp))
                                Text("  对照手机照片 ›")
                            }
                        }
                        if (connected) TextButton(enabled = !busy, onClick = {
                            if (professional && mode != MateSpecMode.Msi) switchMode(MateSpecMode.Msi, simplify = true)
                            else professional = !professional
                        }) { Text(if (!professional) "专业模式" else "简洁模式") }
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp)) {
                        if (busy) LinearProgressIndicator(Modifier.fillMaxSize())
                    }
                }
                if (!connected) {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        CaptureSteps(if (selected == null) 0 else 1, listOf("接入", "授权", "取景"))
                        LensArtwork(selected != null, Modifier.size(94.dp).align(Alignment.CenterHorizontally))
                        Text(when {
                            !supported -> "当前手机不支持光谱采集"
                            busy -> "正在处理…"
                            selected == null -> "接上光谱相机"
                            devices.size == 1 -> "已发现设备"
                            else -> "选择光谱相机"
                        }, style = MaterialTheme.typography.headlineSmall)
                        if (selected != null) DevicePicker(devices, selected, !busy, { selectedDeviceId = it })
                        Text(when {
                            !supported -> "采集需要 ARM64 手机，仍可查看已有记录。"
                            message.isNotBlank() -> message
                            selected == null -> "用支持数据传输的 USB 线连接手机与相机。接好后，设备会显示在这里。"
                            usbManager.hasPermission(selected) -> "已获得访问权限，连接后即可取景。"
                            else -> "点下方按钮，在系统弹窗中选择「允许」。"
                        }, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        if (supported) Button(onClick = {
                            if (selected == null) {
                                refreshDevices()
                                message = if (devices.isEmpty()) "还没找到相机。请检查数据线或手机的 OTG 设置。" else ""
                            } else requestConnection(selected)
                        }, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                            Text(when {
                                busy -> "请稍候…"
                                selected == null -> "重新查找设备"
                                usbManager.hasPermission(selected) -> "连接并取景"
                                else -> "授权并连接"
                            })
                        }
                        TextButton(onClick = { panel = CameraPanel.Records }, enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("查看采集记录  ›") }
                    }
                } else if (values != null) {
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val landscape = maxWidth > maxHeight && maxWidth >= 540.dp
                        val sideWidth = (maxWidth * .4f).coerceIn(280.dp, 380.dp)
                        val bottomLimit = maxHeight * .57f
                        val viewfinder = @Composable {
                            SpectralViewfinder(preview, previewError, mode, band, horizontal, vertical,
                                expanded, { expanded = !expanded }, { panel = CameraPanel.Bands },
                                { band = null }, !busy)
                        }
                        val console = @Composable {
                            if (calibrating && verifying && stored != null) WhiteCheckSteps(stored!!.white.settings,
                                values.optics(), busy, preview != null, message, ::collectReference,
                                { startCalibration(false) }, ::endCalibration)
                            else if (calibrating) CalibrationSteps(dark != null, busy, preview != null, message,
                                ::collectReference, { dark = null; message = "" }, ::endCalibration)
                            else Column(Modifier.fillMaxWidth()) {
                                if (message.isNotBlank()) {
                                    Row(Modifier.fillMaxWidth().clickable {
                                        panel = if (message.startsWith("已保存")) CameraPanel.Records else CameraPanel.Details
                                    }.padding(horizontal = 16.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Text(message, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (message.startsWith("已保存")) BanlanMint else MaterialTheme.colorScheme.onSurface)
                                        Text("详情 ›", color = BanlanGold, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                SpectralControls(mode, values, !busy, preview != null && (spotId == null || spot != null),
                                    professional, spotId != null, wood,
                                    {
                                        if (wood) { wood = false; message = "已切回普通模式，请关闭外置伍德灯" }
                                        else explainWood = true
                                    }, calibration != null,
                                    { startCalibration(false) }, stored != null,
                                    { startCalibration(true) }, histogram.takeIf { preview != null }, tuning, ::autoAdjust,
                                    { switchMode(it) },
                                    { index -> adjust("曝光") { setExposure(index) } },
                                    { gain -> adjust("增益") { setGain(gain) } },
                                    { led -> adjust("补光") { setLed(led) } },
                                    ::save, { panel = CameraPanel.Records }, { panel = CameraPanel.Display })
                            }
                        }
                        when {
                            expanded -> viewfinder()
                            landscape -> Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f)) { viewfinder() }
                                Box(Modifier.width(sideWidth).fillMaxHeight(),
                                    contentAlignment = Alignment.Center) { console() }
                            }
                            else -> Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f)) { viewfinder() }
                                Box(Modifier.heightIn(max = bottomLimit)) { console() }
                            }
                        }
                    }
                }
            }
        }
        if (sheet != null) ModalBottomSheet(
            onDismissRequest = { panel = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (sheet) {
                    CameraPanel.Spots -> {
                        Text("切换小斑点", style = MaterialTheme.typography.titleLarge)
                        LazyColumn {
                            items(spots, key = { it.id }) { choice ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    onSpot?.invoke(choice.id)
                                    panel = null
                                }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(choice.id == spotId, onClick = null)
                                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                        Text(choice.note, style = MaterialTheme.typography.titleMedium)
                                        Text(choice.bodySite, style = MaterialTheme.typography.bodySmall)
                                    }
                                    records.firstOrNull { it.lesionId == choice.id }?.let {
                                        BanlanRecordThumbnail(it, Modifier.size(50.dp))
                                    }
                                }
                            }
                        }
                    }
                    CameraPanel.Reference -> if (phone != null) {
                        Text("对准同一部位 · ${spot?.bodySite.orEmpty()}", style = MaterialTheme.typography.titleMedium)
                        BanlanPhotoPreview(phone.imagePath, "本次手机照片")
                    }
                    CameraPanel.Help -> Column(Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("光谱拍摄小贴士", style = MaterialTheme.typography.titleLarge)
                        Text("01   连接设备", style = MaterialTheme.typography.titleMedium)
                        Text("用 USB 数据线接入相机，允许访问设备。没有反应时，请检查手机是否开启 OTG。")
                        Text("伍德灯模式下使用外部光源，关闭可见补光，画面中留出足够的邻近皮肤。拍后可修正候选轮廓，不做普通反射光分析。")
                        Text("02   留出参照", style = MaterialTheme.typography.titleMedium)
                        Text("把关注部位和一小块邻近皮肤一起拍进来，避开阴影和反光。双指可放大取景画面。")
                        Text("选好波段，保持画面稳定，点「自动调参」。系统会依次调整曝光和增益。调参后请验证白板或重做校准。")
                        Text("直方图按当前 MSI 预览的 0–255 亮度统计，亮度达到 255 计入预览饱和比例。拼图包含所有可见波段，显示拉伸会影响读数，不能据此确认传感器已饱和。")
                        Text("完整校准可保留 24 小时。重连或超过 30 分钟需验证白板，环境光或距离改变也请主动验证。")
                        Text("03   拍摄与回看", style = MaterialTheme.typography.titleMedium)
                        Text(if (spotId == null) "切到 MSI，点「采集单帧」。复核时选小斑点，也可以稍后从采集记录中关联。"
                            else "点「拍下来」后核对部位。可先存到足迹，下次再选区分析。")
                        Button(onClick = { panel = null }, modifier = Modifier.fillMaxWidth()) { Text("知道了") }
                    }
                    CameraPanel.Device -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("当前设备", style = MaterialTheme.typography.titleLarge)
                        val device = devices.firstOrNull { it.deviceId == connectedId }
                        Text(device?.displayName() ?: "MateSpec Thumb", Modifier.padding(vertical = 12.dp))
                        OutlinedButton(onClick = { disconnect(); message = "相机已断开，可重新连接。" },
                            modifier = Modifier.fillMaxWidth(), enabled = !busy) { Text("断开相机") }
                    }
                    CameraPanel.Display -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("显示设置", style = MaterialTheme.typography.titleLarge)
                        MirrorOption("水平镜像", horizontal) { horizontal = it }
                        MirrorOption("垂直镜像", vertical) { vertical = it }
                        Text("双指缩放，放大后可拖动画面，双击还原。镜像和缩放只影响预览。",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("RAW 和 RGB 用于取景。切到 MSI 采集单帧，会在本机保存全部波段的 RAW 与 ENVI 数据。",
                            Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                    CameraPanel.Bands -> if (active != null) BandPicker(active, band) {
                        band = it
                        panel = null
                    }
                    CameraPanel.Records -> CaptureFiles(captures, records, spots, if (spotId == null) { file ->
                        panel = null
                        review = file.name
                    } else null) { file ->
                        panel = null
                        export(file.name)
                    }
                    CameraPanel.Details -> Text(message, Modifier.verticalScroll(rememberScrollState()))
                }
            }
        }
    }
}

private fun UsbDevice.displayName() =
    "${productName ?: "USB 相机"} · %04X:%04X".format(vendorId, productId)

@Composable
private fun DevicePicker(devices: List<UsbDevice>, selected: UsbDevice?, enabled: Boolean,
    select: (Int) -> Unit) {
    for (device in devices) {
        val chosen = device == selected
        Surface(onClick = { select(device.deviceId) }, enabled = enabled, shape = MaterialTheme.shapes.medium,
            color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(chosen, onClick = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(device.productName ?: "USB 相机", style = MaterialTheme.typography.titleSmall)
                    Text("USB  ·  %04X:%04X".format(device.vendorId, device.productId),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

}

@Composable
private fun MirrorOption(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label })
    }
}

/** 波段列表按 SDK 返回顺序排列，索引用于请求实际的单波段帧。 */
@Composable
private fun BandPicker(active: MateSpecRuntime, selected: MateSpecBand?, onPick: (MateSpecBand?) -> Unit) {
    val bands by produceState<List<MateSpecBand>?>(null, active) {
        value = withContext(Dispatchers.IO) { runCatching { active.bands() }.getOrDefault(emptyList()) }
    }
    Text("选择预览波段", style = MaterialTheme.typography.titleLarge)
    Text("仅改变预览，采集仍保存全部波段。")
    LazyColumn(Modifier.fillMaxWidth()) {
        item { FilterChip(selected == null, { onPick(null) }, { Text("全部波段") }) }
        val list = bands
        when {
            list == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            list.isEmpty() -> item { Text("未读取到波段信息，请等待校准完成后重新打开。") }
            else -> items(list.chunked(3)) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { choice ->
                        FilterChip(choice == selected, { onPick(choice) }, { Text(choice.label) },
                            modifier = Modifier.weight(1f))
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

internal fun captureTime(file: File): String = runCatching {
    LocalDateTime.parse(file.name, DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"))
        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"))
}.getOrDefault(file.name)

/** 从实际完成的采集目录读取历史记录，旧版保存的数据也可以导出。 */
@Composable
private fun CaptureFiles(root: File, records: List<CaptureRecord>, spots: List<Lesion>,
    onLink: ((File) -> Unit)?, export: (File) -> Unit) {
    val linked = remember(records) { records.filter { it.hasSpectrum }.associateBy { it.spectralName } }
    val files by produceState<List<File>?>(null, root) {
        value = withContext(Dispatchers.IO) {
            root.completedSpectra()
        }
    }
    Text("采集记录", style = MaterialTheme.typography.titleLarge)
    Text("ZIP 含原始光谱、设备信息及已保存的分析。" + if (onLink == null) "在「我的 → 光谱设备管理」可关联旧记录。" else "", style = MaterialTheme.typography.bodySmall)
    val list = files
    when {
        list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        list.isEmpty() -> Text("暂无采集记录，连接相机后用 MSI 采集单帧。")
        else -> LazyColumn {
            items(list, key = { it.name }) { file ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(captureTime(file), style = MaterialTheme.typography.bodyMedium)
                        val owner = spots.find { it.id == linked[file.name]?.lesionId }
                        Text(owner?.let { "${it.note} · ${it.bodySite}" } ?: "未关联", style = MaterialTheme.typography.labelSmall, color = BanlanGold)
                    }
                    if (onLink != null && file.name !in linked) TextButton(onClick = { onLink(file) }) { Text("关联") }
                    TextButton(onClick = { export(file) }) { Text("导出 ZIP") }
                }
                HorizontalDivider()
            }
        }
    }
}

/** 设备管理和足迹共用系统文件选择器，始终导出用户指定的采集。 */
@Composable
internal fun rememberSpectrumExport(onBusy: (Boolean) -> Unit, notify: (String) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportName by rememberSaveable { mutableStateOf<String?>(null) }
    val captures = context.spectralRoot
    val exportCapture = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val directory = exportName?.let { captures.spectralFolder(it) }
        exportName = null
        if (uri != null && directory != null) scope.launch {
            onBusy(true)
            notify("正在导出光谱数据…")
            try {
                withContext(Dispatchers.IO) {
                    check(File(directory, "capture-metadata.json").isFile) { "原始文件已不存在" }
                    val output = requireNotNull(context.contentResolver.openOutputStream(uri, "wt"))
                    ZipOutputStream(output).use { zip ->
                        directory.walkTopDown().filter { it.isFile }.forEach { file ->
                            val relative = file.relativeTo(directory).invariantSeparatorsPath
                            zip.putNextEntry(ZipEntry(relative))
                            file.inputStream().use { it.copyTo(zip) }
                            zip.closeEntry()
                        }
                    }
                }
                notify("光谱数据已导出为 ZIP 文件。")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notify(error.message ?: "导出失败，请重试。")
            } finally { onBusy(false) }
        }
    }
    return { name ->
        exportName = name
        exportCapture.launch("斑斓光谱-$name.zip")
    }
}
