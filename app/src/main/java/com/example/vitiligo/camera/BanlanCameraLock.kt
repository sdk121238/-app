package com.example.vitiligo.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.view.PreviewView
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Observes actual Camera2 states, including the still request emitted by ImageCapture. */
internal class BanlanCaptureResults : CameraCaptureSession.CaptureCallback() {
    internal data class Frame(
        val number: Long,
        val ae: Int?,
        val awb: Int?,
        val af: Int?,
        val requestedLocks: Boolean,
    ) {
        val focused get() = af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
        val converged get() = focused &&
            ae == CaptureResult.CONTROL_AE_STATE_CONVERGED &&
            awb == CaptureResult.CONTROL_AWB_STATE_CONVERGED
        val locked get() = focused && requestedLocks &&
            ae == CaptureResult.CONTROL_AE_STATE_LOCKED &&
            awb == CaptureResult.CONTROL_AWB_STATE_LOCKED
    }

    val preview = MutableStateFlow<Frame?>(null)
    private val still = MutableStateFlow<Frame?>(null)

    override fun onCaptureCompleted(
        session: CameraCaptureSession,
        request: CaptureRequest,
        result: TotalCaptureResult,
    ) {
        val stream = when (request.get(CaptureRequest.CONTROL_CAPTURE_INTENT)) {
            CaptureRequest.CONTROL_CAPTURE_INTENT_PREVIEW -> preview
            CaptureRequest.CONTROL_CAPTURE_INTENT_STILL_CAPTURE -> still
            else -> return
        }
        val frame = Frame(
            number = result.frameNumber,
            ae = result.get(CaptureResult.CONTROL_AE_STATE),
            awb = result.get(CaptureResult.CONTROL_AWB_STATE),
            af = result.get(CaptureResult.CONTROL_AF_STATE),
            requestedLocks = request.get(CaptureRequest.CONTROL_AE_LOCK) == true &&
                request.get(CaptureRequest.CONTROL_AWB_LOCK) == true,
        )
        stream.value = frame
    }

    fun stillLocked(afterFrame: Long): Boolean? =
        still.value?.takeIf { it.number > afterFrame }?.locked
}

@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
internal class BanlanCameraLock private constructor(
    private val camera: Camera,
    private val interop: Camera2CameraControl,
    private val results: BanlanCaptureResults,
    private val executor: Executor,
) {
    suspend fun acquire(view: PreviewView): Long? = withTimeoutOrNull(BanlanCaptureSettings.lockTimeoutMs) {
        val baseline = results.preview.value?.number ?: -1
        val point = view.meteringPointFactory.createPoint(view.width / 2f, view.height / 2f)
        val focus = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).disableAutoCancel().build()
        if (!camera.cameraInfo.isFocusMeteringSupported(focus) ||
            !camera.cameraControl.startFocusAndMetering(focus).await(executor).isFocusSuccessful
        ) return@withTimeoutOrNull null
        val converged = results.preview.filterNotNull().first { it.number > baseline && it.converged }
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
            .build()
        interop.addCaptureRequestOptions(options).await(executor)
        results.preview.filterNotNull().first { it.number > converged.number && it.locked }.number
    }

    fun isStillLocked(afterFrame: Long): Boolean? = results.stillLocked(afterFrame)
    fun isPreviewLocked(atOrAfterFrame: Long): Boolean =
        results.preview.value?.let { it.number >= atOrAfterFrame && it.locked } == true

    fun release() {
        runCatching { interop.clearCaptureRequestOptions() }
        runCatching { camera.cameraControl.cancelFocusAndMetering() }
    }

    companion object {
        fun probe(camera: Camera, results: BanlanCaptureResults, executor: Executor): BanlanCameraLock? {
            val info = Camera2CameraInfo.from(camera.cameraInfo)
            if (info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) != true ||
                info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) != true ||
                info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    ?.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) != true ||
                (info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) <= 0f
            ) return null
            return BanlanCameraLock(camera, Camera2CameraControl.from(camera.cameraControl), results, executor)
        }
    }
}

private suspend fun <T> ListenableFuture<T>.await(executor: Executor): T = suspendCancellableCoroutine { continuation ->
    addListener({
        if (continuation.isActive) {
            try {
                continuation.resume(get())
            } catch (error: Exception) {
                continuation.resumeWithException(error)
            }
        }
    }, executor)
}
