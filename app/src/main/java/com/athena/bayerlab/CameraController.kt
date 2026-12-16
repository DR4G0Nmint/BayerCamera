package com.athena.bayerlab

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.MediaStore
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.heifwriter.HeifWriter
import java.io.File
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var surface: Surface? = null
    private var previewBuilder: CaptureRequest.Builder? = null
    private var closed = false
    private var opening = false
    private var deviceClosing = false
    private var pendingOpen: (() -> Unit)? = null
    private var openToken = 0
    private var openAttempts = 0
    private var cameraId = "0"
    private var captureFormat: CaptureFormat = CaptureFormat.JPG
    private var jpegRotation = 90
    var rotation = 90
    var mirror = false
    var flash = false
    var zoom = 1f

    private fun applyZoom(req: CaptureRequest.Builder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            req.set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
        } else {
            val ch = runCatching { mgr.getCameraCharacteristics(cameraId) }.getOrNull() ?: return
            val active = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
            val maxZoom = ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
            val z = zoom.coerceIn(1f, maxZoom)
            val w = (active.width() / z).toInt().coerceAtLeast(1)
            val h = (active.height() / z).toInt().coerceAtLeast(1)
            val cx = active.centerX()
            val cy = active.centerY()
            req.set(
                CaptureRequest.SCALER_CROP_REGION,
                Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
            )
        }
    }

    fun updateZoom(ratio: Float) {
        zoom = ratio
        handler.post {
            val b = previewBuilder ?: return@post
            applyZoom(b)
            runCatching { session?.setRepeatingRequest(b.build(), null, handler) }
        }
    }

    fun previewSize(id: String = cameraId): Size = runCatching {
        val ch = mgr.getCameraCharacteristics(id)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val sizes = map?.getOutputSizes(SurfaceTexture::class.java) ?: emptyArray()
        val capture = map?.getOutputSizes(ImageFormat.JPEG)
            ?.maxByOrNull { it.width.toLong() * it.height }
        val targetAspect = capture?.let { it.width.toFloat() / it.height }
        val sameAspect = if (targetAspect != null) {
            sizes.filter { Math.abs(it.width.toFloat() / it.height - targetAspect) < 0.01f }
        } else emptyList()
        val pool = (if (sameAspect.isNotEmpty()) sameAspect else sizes.toList())
            .filter { it.width <= 1920 && it.height <= 1080 }
        pool.maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.filter { it.width <= 1920 && it.height <= 1080 }
                .maxByOrNull { it.width.toLong() * it.height }
            ?: sizes.minByOrNull { it.width.toLong() * it.height }
            ?: Size(1280, 720)
    }.getOrDefault(Size(1280, 720))

    fun start(tv: TextureView, id: String) {
        if (closed) return
        pendingOpen = { openNow(tv, id) }
        if (opening || device != null) {
            closeCurrent()
        } else if (!deviceClosing) {
            drainPending()
        }
    }

    fun stop() {
        pendingOpen = null
        closeCurrent()
    }

    private fun drainPending() {
        if (closed || opening || device != null || deviceClosing) return
        val p = pendingOpen ?: return
        pendingOpen = null
        p()
    }

    private fun closeCurrent() {
        runCatching { session?.close() }
        session = null
        runCatching { reader?.close() }
        reader = null
        runCatching { surface?.release() }
        surface = null
        previewBuilder = null
        val d = device
        if (d != null) {
            device = null
            deviceClosing = true
            runCatching { d.close() }
        }
        if (opening) openToken++
    }

    private fun openNow(tv: TextureView, id: String) {
        opening = true
        openAttempts = 0
        val token = ++openToken
        val ch = runCatching { mgr.getCameraCharacteristics(id) }.getOrNull() ?: run {
            opening = false
            return
        }
        cameraId = id
        rotation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        mirror = ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        // The app is portrait only, so the display adds no rotation.
        jpegRotation = if (mirror) (360 - rotation) % 360 else rotation % 360
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: run {
            opening = false
            return
        }
        val prev = previewSize(id)
        val outSizes = map.getOutputSizes(ImageFormat.JPEG)
        val jpeg = outSizes?.maxByOrNull { it.width.toLong() * it.height } ?: prev
        tv.surfaceTexture?.setDefaultBufferSize(prev.width, prev.height)
        val s = Surface(tv.surfaceTexture)
        surface = s
        val r = ImageReader.newInstance(jpeg.width, jpeg.height, ImageFormat.JPEG, 2)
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
                    CaptureFormat.HEIC -> {
                        val src = ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                        val bitmap = ImageDecoder.decodeBitmap(src)
                        encodeHeic(ctx, bitmap)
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
            mainHandler.post { onPhoto(bmp, uri, err) }
        }, handler)

        lateinit var attempt: () -> Unit
        val cb = object : CameraDevice.StateCallback() {
            override fun onOpened(cam: CameraDevice) {
                if (closed || token != openToken || pendingOpen != null) {
                    opening = false
                    deviceClosing = true
                    cam.close()
                    return
                }
                opening = false
                openAttempts = 0
                device = cam
                try {
                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                    req.addTarget(s)
                    req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    applyZoom(req)
                    previewBuilder = req
                    cam.createCaptureSession(
                        listOf(s, r.surface),
                        object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(cs: CameraCaptureSession) {
                                if (closed || token != openToken) return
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

            override fun onDisconnected(cam: CameraDevice) {
                opening = false
                device = null
                deviceClosing = true
                cam.close()
            }

            override fun onError(cam: CameraDevice, error: Int) {
                cam.close()
                opening = false
                if (closed || token != openToken) {
                    if (closed) thread.quitSafely() else mainHandler.post { drainPending() }
                    return
                }
                if (openAttempts < 5) {
                    openAttempts++
                    handler.postDelayed(
                        { if (!closed && device == null && !deviceClosing && token == openToken) attempt() },
                        250L
                    )
                }
            }

            override fun onClosed(cam: CameraDevice) {
                deviceClosing = false
                opening = false
                if (closed) thread.quitSafely() else mainHandler.post { drainPending() }
            }
        }
        attempt = {
            if (closed || token != openToken) {
                opening = false
                if (closed) thread.quitSafely()
            } else {
                val result = runCatching { mgr.openCamera(id, cb, handler) }
                if (result.isFailure) {
                    if (openAttempts < 5) {
                        openAttempts++
                        handler.postDelayed(
                            { if (!closed && device == null && !deviceClosing && token == openToken) attempt() },
                            250L
                        )
                    } else {
                        opening = false
                    }
                }
            }
        }
        attempt()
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
            applyZoom(req)
            cs.capture(req.build(), null, handler)
        } catch (e: Throwable) {
            onPhoto(null, null, e.message ?: "Capture failed")
        }
    }

    fun close() {
        if (closed) return
        closed = true
        pendingOpen = null
        openToken++
        closeCurrent()
        if (!opening && !deviceClosing) thread.quitSafely()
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
 * Fill the view while keeping the image aspect ratio, and mirror the front camera.
 */
fun applyTransform(tv: TextureView, bufW: Int, bufH: Int, rotation: Int, mirror: Boolean) {
    val vw = tv.width.toFloat()
    val vh = tv.height.toFloat()
    if (bufW <= 0 || bufH <= 0 || vw <= 0f || vh <= 0f) return
    val sideways = rotation == 90 || rotation == 270
    val contentW = if (sideways) bufH.toFloat() else bufW.toFloat()
    val contentH = if (sideways) bufW.toFloat() else bufH.toFloat()
    // TextureView stretches the buffer to the view. Scale each axis back to a
    // uniform fill scale so the picture keeps its shape and still fills the view.
    val fill = max(vw / contentW, vh / contentH)
    val sx = fill * contentW / vw
    val sy = fill * contentH / vh
    val m = Matrix()
    m.setScale(if (mirror) -sx else sx, sy, vw / 2f, vh / 2f)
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

private fun encodeHeic(ctx: Context, bitmap: Bitmap): ByteArray {
    val file = File(ctx.cacheDir, "capture_${System.nanoTime()}.heic")
    try {
        val writer = HeifWriter.Builder(
            file.absolutePath,
            bitmap.width,
            bitmap.height,
            HeifWriter.INPUT_MODE_BITMAP
        ).setQuality(95).build()
        writer.start()
        writer.addBitmap(bitmap)
        writer.stop(5000)
        return file.readBytes()
    } finally {
        file.delete()
    }
}

data class CameraOption(val id: String, val label: String, val front: Boolean, val zoom: Float = 1f)

private data class LensInfo(
    val id: String,
    val front: Boolean,
    val strength: Float?,
    val maxZoom: Float
)

private fun formatZoom(zoom: Float): String {
    val v = Math.round(zoom * 2f) / 2f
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
        val maxZoom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper ?: 1f
        } else {
            ch.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        }
        LensInfo(id, front, strength, maxZoom)
    }
    val rear = rows.filter { !it.front }
    val frontList = rows.filter { it.front }
    val reference = (rear.firstOrNull { it.id == "0" } ?: rear.firstOrNull())?.strength
    fun relativeZoom(info: LensInfo): Float? {
        val s = info.strength ?: return null
        val ref = reference ?: return null
        if (ref <= 0f) return null
        return s / ref
    }
    val rearLenses = rear.mapIndexed { i, r ->
        val z = relativeZoom(r)
        Triple(r, z, if (z != null) formatZoom(z) else "Rear ${i + 1}")
    }.sortedBy { it.second ?: 1f }
    val options = mutableListOf<CameraOption>()
    rearLenses.forEach { (r, _, label) ->
        options.add(CameraOption(r.id, label, false, 1f))
    }
    val main = rearLenses.minByOrNull { Math.abs((it.second ?: 1f) - 1f) }
    if (main != null) {
        val lensZooms = rearLenses.mapNotNull { it.second }
        listOf(2f, 4f).filter { z ->
            z <= main.first.maxZoom && lensZooms.none { Math.abs(it - z) < 0.15f }
        }.forEach { z ->
            options.add(CameraOption(main.first.id, formatZoom(z), false, z))
        }
    }
    val frontOptions = frontList.sortedBy { it.strength ?: Float.MAX_VALUE }.mapIndexed { i, f ->
        val label = when {
            frontList.size == 1 -> "Front"
            i == 0 -> "Front wide"
            i == 1 -> "Front normal"
            else -> "Front ${formatZoom(relativeZoom(f) ?: 1f)}"
        }
        CameraOption(f.id, label, true, 1f)
    }
    options + frontOptions
}.getOrDefault(listOf(CameraOption("0", "1x", false)))

fun decodeThumb(ctx: Context, uri: Uri): ImageBitmap? = runCatching {
    val src = ImageDecoder.createSource(ctx.contentResolver, uri)
    val bmp: Bitmap = ImageDecoder.decodeBitmap(src) { d, info, _ ->
        d.setTargetSize(max(1, info.size.width / 8), max(1, info.size.height / 8))
    }
    bmp.asImageBitmap()
}.getOrNull()
