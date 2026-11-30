package com.zerone.photowise.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.camera2.CaptureRequest
import android.util.Size
import android.view.Surface
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.zerone.photowise.guidance.AwbMode
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * CameraX 封装：预览 + 逐帧分析 + 变焦/曝光控制。
 *
 * 设计要点：
 * 1. ImageAnalysis 直接输出 RGBA_8888，跳过 YUV 转换（省一次全图 CPU 拷贝）。
 * 2. 单线程分析器 + KEEP_ONLY_LATEST，保证不会排队堆积。
 * 3. 复用两块 Bitmap（源 + 旋转后），避免每帧分配造成的 GC 抖动。
 */
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val onFrame: (Bitmap) -> Unit
) {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    @Volatile
    private var camera: Camera? = null
    private var analysis: ImageAnalysis? = null
    private var imageCapture: ImageCapture? = null

    private var srcBitmap: Bitmap? = null
    private var dstBitmap: Bitmap? = null
    private val drawPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    var zoomMin = 1f
        private set
    var zoomMax = 1f
        private set
    var exposureMin = 0
        private set
    var exposureMax = 0
        private set
    var frameWidth = 0
        private set
    var frameHeight = 0
        private set

    fun start() {
        previewView.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching { bind(future.get()) }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bind(provider: ProcessCameraProvider) {
        provider.unbindAll()

        val preview = Preview.Builder().build().also {
            it.setSurfaceProvider(previewView.surfaceProvider)
        }

        val selector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(640, 480),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        val ia = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(selector)
            .build()

        ia.setAnalyzer(executor) { proxy -> analyze(proxy) }

        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()

        camera = runCatching {
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                ia,
                capture
            )
        }.getOrElse {
            provider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                preview,
                ia
            )
        }
        imageCapture = if (camera != null && provider.isBound(capture)) capture else null
        analysis = ia

        camera?.let { c ->
            val zs = c.cameraInfo.zoomState.value
            if (zs != null) {
                zoomMin = zs.minZoomRatio
                zoomMax = zs.maxZoomRatio
            }
            val es = c.cameraInfo.exposureState
            exposureMin = es.exposureCompensationRange.lower
            exposureMax = es.exposureCompensationRange.upper
        }
    }

    private fun analyze(proxy: ImageProxy) {
        try {
            val w = proxy.width
            val h = proxy.height
            val plane = proxy.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            // RGBA_8888 输出时行可能有 padding，需要按 padded 宽度建源图
            val rowPadding = rowStride - pixelStride * w
            val paddedW = w + rowPadding / pixelStride

            var src = srcBitmap
            if (src == null || src.width != paddedW || src.height != h) {
                src = Bitmap.createBitmap(paddedW, h, Bitmap.Config.ARGB_8888)
                srcBitmap = src
            }
            plane.buffer.rewind()
            src.copyPixelsFromBuffer(plane.buffer)

            val rot = proxy.imageInfo.rotationDegrees
            val swap = rot % 180 != 0
            val dw = if (swap) h else w
            val dh = if (swap) w else h

            var dst = dstBitmap
            if (dst == null || dst.width != dw || dst.height != dh) {
                dst = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888)
                dstBitmap = dst
            }

            val canvas = Canvas(dst)
            canvas.save()
            when (rot) {
                90 -> {
                    canvas.translate(dw.toFloat(), 0f)
                    canvas.rotate(90f)
                }
                180 -> {
                    canvas.translate(dw.toFloat(), dh.toFloat())
                    canvas.rotate(180f)
                }
                270 -> {
                    canvas.translate(0f, dh.toFloat())
                    canvas.rotate(270f)
                }
            }
            // 只绘制可见区域，丢弃行 padding
            canvas.drawBitmap(src, Rect(0, 0, w, h), Rect(0, 0, w, h), drawPaint)
            canvas.restore()

            frameWidth = dw
            frameHeight = dh
            onFrame(dst)
        } catch (_: Throwable) {
            // 单帧失败不影响整体流程
        } finally {
            proxy.close()
        }
    }

    /** 读取相机当前真实变焦比（可能因设备裁剪策略与设定值不同） */
    fun liveZoom(): Float =
        camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: zoomMin

    fun setZoom(ratio: Float) {
        val c = camera ?: return
        val target = ratio.coerceIn(zoomMin, zoomMax)
        ContextCompat.getMainExecutor(context).execute {
            runCatching { c.cameraControl.setZoomRatio(target) }
        }
    }

    fun canCapture(): Boolean = imageCapture != null

    fun takePicture(onJpeg: (ByteArray) -> Unit, onError: (String) -> Unit) {
        val capture = imageCapture
        if (capture == null) {
            onError("拍照还没准备好")
            return
        }
        val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
        capture.targetRotation = rotation
        capture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    onJpeg(bytes)
                } catch (t: Throwable) {
                    onError(t.message ?: "保存失败")
                } finally {
                    image.close()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                onError(exception.message ?: "拍照失败")
            }
        })
    }

    fun setExposureIndex(index: Int) {
        val c = camera ?: return
        val target = index.coerceIn(exposureMin, exposureMax)
        ContextCompat.getMainExecutor(context).execute {
            runCatching { c.cameraControl.setExposureCompensationIndex(target) }
        }
    }

    fun isReady(): Boolean = camera != null

    fun previewReady(): Boolean = previewView.width > 1 && previewView.height > 1

    /** 曝光和白平衡。测光点另走 [meterFace]，避免预览还没布局好时丢掉脸的位置。 */
    fun setScene(ev: Int, awb: AwbMode) {
        val c = camera ?: return
        val target = ev.coerceIn(exposureMin, exposureMax)
        ContextCompat.getMainExecutor(context).execute {
            runCatching { c.cameraControl.setExposureCompensationIndex(target) }
            runCatching { applyAwb(c, awb) }
        }
    }

    /** nx、ny 是分析帧上的归一化坐标，按预览的居中裁切换算到画面上。 */
    fun meterFace(nx: Float, ny: Float) {
        val c = camera ?: return
        ContextCompat.getMainExecutor(context).execute {
            runCatching { meter(c, nx, ny) }
        }
    }

    fun clearMetering() {
        val c = camera ?: return
        ContextCompat.getMainExecutor(context).execute {
            runCatching { c.cameraControl.cancelFocusAndMetering() }
        }
    }

    private fun applyAwb(camera: Camera, mode: AwbMode) {
        val request = when (mode) {
            AwbMode.AUTO -> CaptureRequest.CONTROL_AWB_MODE_AUTO
            AwbMode.DAYLIGHT -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
            AwbMode.CLOUDY -> CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            AwbMode.INCANDESCENT -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
        }
        val options = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, request)
            .build()
        Camera2CameraControl.from(camera.cameraControl).captureRequestOptions = options
    }

    private fun meter(camera: Camera, nx: Float, ny: Float) {
        val vw = previewView.width
        val vh = previewView.height
        if (vw <= 1 || vh <= 1) return
        val iw = frameWidth
        val ih = frameHeight
        val vx: Float
        val vy: Float
        if (iw <= 0 || ih <= 0) {
            vx = nx * vw
            vy = ny * vh
        } else {
            val scale = max(vw.toFloat() / iw, vh.toFloat() / ih)
            val dw = iw * scale
            val dh = ih * scale
            val ox = (vw - dw) / 2f
            val oy = (vh - dh) / 2f
            vx = ox + nx * dw
            vy = oy + ny * dh
        }
        val point = previewView.meteringPointFactory.createPoint(
            vx.coerceIn(0f, vw - 1f),
            vy.coerceIn(0f, vh - 1f),
            0.2f
        )
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).disableAutoCancel().build()
        camera.cameraControl.startFocusAndMetering(action)
    }

    fun stop() {
        analysis?.clearAnalyzer()
        analysis = null
        imageCapture = null
        camera = null
    }
}
