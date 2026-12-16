package com.athena.bayerlab

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

/** Camera2 preview and JPEG photo capture for one camera at a time. */
class CameraController(
    private val ctx: Context,
    private val onPhoto: (ImageBitmap?, Uri?, String?) -> Unit
) {
    private val mgr = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("bayerlab-cam").also { it.start() }
    private val handler = Handler(thread.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var surface: Surface? = null
    private var closed = false
    private var cameraId = "0"
    private var captureFormat: CaptureFormat = CaptureFormat.JPG
    private var jpegRotation = 90
    var rotation = 90
    var mirror = false
    var flash = false

    fun previewSize(): Size = runCatching {
        val ch = mgr.getCameraCharacteristics(cameraId)
        val sizes = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        sizes.filter { it.width <= 1920 && it.height <= 1080 }
            .maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.minByOrNull { it.width.toLong() * it.height }
            ?: Size(1280, 720)
    }.getOrDefault(Size(1280, 720))

    fun start(tv: TextureView, id: String, outputFormat: Int = ImageFormat.JPEG) {
        if (closed || device != null) return
        cameraId = id
        val ch = mgr.getCameraCharacteristics(id)
        rotation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        mirror = ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        // The app is portrait only, so the display adds no rotation.
        jpegRotation = if (mirror) (360 - rotation) % 360 else rotation % 360
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return
        val prev = previewSize()
        val outSizes = map.getOutputSizes(outputFormat) ?: map.getOutputSizes(ImageFormat.JPEG)
        val jpeg = outSizes?.maxByOrNull { it.width.toLong() * it.height } ?: prev
        tv.surfaceTexture?.setDefaultBufferSize(prev.width, prev.height)
        val s = Surface(tv.surfaceTexture)
        surface = s
        val r = ImageReader.newInstance(jpeg.width, jpeg.height, outputFormat, 2)
        reader = r
        r.setOnImageAvailableListener({ ir ->
            val img = runCatching { ir.acquireNextImage() }.getOrNull()
                ?: return@setOnImageAvailableListener
            var bmp: ImageBitmap? = null
            var uri: Uri? = null
            var err: String? = null
            try {
                val buf = img.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                val outBytes = when (captureFormat) {
                    CaptureFormat.PNG -> {
                        val src = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                        val bitmap = ImageDecoder.decodeBitmap(src)
                        val bos = java.io.ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bos)
                        bos.toByteArray()
                    }
                    else -> bytes
                }
                uri = saveImage(ctx, outBytes, captureFormat)
                if (uri != null) bmp = decodeThumb(ctx, uri)
                else err = "Could not save the photo"
            } catch (e: Throwable) {
                err = e.message ?: "Capture failed"
            } finally {
                img.close()
            }
            handler.post { onPhoto(bmp, uri, err) }
        }, handler)

        val cb = object : CameraDevice.StateCallback() {
            override fun onOpened(cam: CameraDevice) {
                if (closed) {
                    cam.close()
                    return
                }
                device = cam
                try {
                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    req.addTarget(s)
                    req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    cam.createCaptureSession(
                        listOf(s, r.surface),
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(cs: CameraCaptureSession) {
                                if (closed) return
                                session = cs
                                runCatching { cs.setRepeatingRequest(req.build(), null, handler) }
                            }

                            override fun onConfigureFailed(cs: CameraCaptureSession) = Unit
                        },
                        handler
                    )
                } catch (_: Throwable) {
                }
            }

            override fun onDisconnected(cam: CameraDevice) = close()
            override fun onError(cam: CameraDevice, error: Int) = cam.close()
        }
        runCatching { mgr.openCamera(id, cb, handler) }
    }

    fun takePhoto(format: CaptureFormat = CaptureFormat.JPG) {
        captureFormat = format

        val d = device
        val cs = session
        val r = reader
        if (d == null || cs == null || r == null) {
            onPhoto(null, null, "Camera is not ready")
            return
        }
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
            req.addTarget(r.surface)
            req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            req.set(CaptureRequest.JPEG_ORIENTATION, jpegRotation)
            req.set(
                CaptureRequest.FLASH_MODE,
                if (flash) CaptureRequest.FLASH_MODE_SINGLE else CaptureRequest.FLASH_MODE_OFF
            )
            cs.capture(req.build(), null, handler)
        } catch (e: Throwable) {
            onPhoto(null, null, e.message ?: "Capture failed")
        }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { reader?.close() }
        reader = null
        runCatching { surface?.release() }
        surface = null
        thread.quitSafely()
    }
}

fun pickCameraId(ctx: Context, front: Boolean): String = runCatching {
    val mgr = ctx.getSystemService(CameraManager::class.java)
    val want = if (front) CameraCharacteristics.LENS_FACING_FRONT
    else CameraCharacteristics.LENS_FACING_BACK
    mgr.cameraIdList.firstOrNull { id ->
        mgr.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == want
    } ?: mgr.cameraIdList.firstOrNull() ?: "0"
}.getOrDefault("0")

/**
 * The camera layer already turns the buffer to the natural portrait direction.
 * Only scale it to fill the view without stretch, and mirror the front camera.
 */
fun applyTransform(tv: TextureView, bufW: Int, bufH: Int, rotation: Int, mirror: Boolean) {
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (bufW <= 0 || bufH <= 0 || vw <= 0f || vh <= 0f) return
    val sideways = rotation == 90 || rotation == 270
    val contentW = if (sideways) bufH.toFloat() else bufW.toFloat()
    val contentH = if (sideways) bufW.toFloat() else bufH.toFloat()
    val scale = max(vw / contentW, vh / contentH)
    val cx = vw / 2f
    val cy = vh / 2f
    val m = Matrix()
    m.postScale(scale, scale, cx, cy)
    if (mirror) m.postScale(-1f, 1f, cx, cy)
    tv.setTransform(m)
}

fun saveImage(ctx: Context, bytes: ByteArray, format: CaptureFormat): Uri? = runCatching {
    val name = "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "." + format.ext
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, format.mime)
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BayerLab")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = ctx.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    resolver.openOutputStream(uri)?.use { it.write(bytes) }
    resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    uri
}.getOrNull()

fun saveJpeg(ctx: Context, bytes: ByteArray): Uri? = saveImage(ctx, bytes, CaptureFormat.JPG)

data class CameraOption(val id: String, val label: String, val front: Boolean)

private data class LensInfo(val id: String, val front: Boolean, val strength: Float?)

private fun formatZoom(zoom: Float, snapHalf: Boolean): String {
    val v = if (snapHalf) Math.round(zoom * 2f) / 2f else Math.round(zoom * 10f) / 10f
    return if (Math.abs(v - v.toInt()) < 0.05f) "${v.toInt()}x"
    else String.format(Locale.US, "%.1fx", v)
}

fun cameraOptions(ctx: Context): List<CameraOption> = runCatching {
    val mgr = ctx.getSystemService(CameraManager::class.java)
    val rows = mgr.cameraIdList.map { id ->
        val ch = mgr.getCameraCharacteristics(id)
        val front = ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        val focal = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        val sensorWidth = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        val strength = if (focal != null && focal > 0f && sensorWidth != null && sensorWidth > 0f) {
            focal / sensorWidth
        } else null
        LensInfo(id, front, strength)
    }
    val rear = rows.filter { !it.front }
    val frontList = rows.filter { it.front }
    val reference = (rear.firstOrNull { it.id == "0" } ?: rear.firstOrNull())?.strength
    fun zoom(info: LensInfo): Float? {
        val s = info.strength ?: return null
        val ref = reference ?: return null
        if (ref <= 0f) return null
        return s / ref
    }
    rear.mapIndexed { i, r ->
        val z = zoom(r)
        CameraOption(r.id, if (z != null) formatZoom(z, snapHalf = true) else "Rear ${i + 1}", false)
    } + frontList.mapIndexed { i, f ->
        val z = zoom(f)
        val label = if (z == null || frontList.size == 1) "Front" else "Front ${formatZoom(z, snapHalf = false)}"
        CameraOption(f.id, label, true)
    }
}.getOrDefault(listOf(CameraOption("0", "1x", false)))

fun decodeThumb(ctx: Context, uri: Uri): ImageBitmap? = runCatching {
    val src = ImageDecoder.createSource(ctx.contentResolver, uri)
    val bmp: Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
        d.setTargetSize(max(1, info.size.width / 8), max(1, info.size.height / 8))
    }
    bmp.asImageBitmap()
}.getOrNull()
