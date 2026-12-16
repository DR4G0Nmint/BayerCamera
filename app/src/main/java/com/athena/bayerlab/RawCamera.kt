package com.athena.bayerlab

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import java.io.File
import java.io.FileOutputStream

/** Takes one raw frame through Camera2 and writes it as a DNG. */
class RawCamera(private val ctx: Context) {

    data class Shot(
        val dng: File,
        val raw: File,
        val width: Int,
        val height: Int,
        val cfa: Int,
        val pattern: String
    )

    private val manager = ctx.getSystemService(CameraManager::class.java)
    private var thread: HandlerThread? = null
    private var device: CameraDevice? = null
    private var reader: ImageReader? = null
    @Volatile
    private var pendingResult: TotalCaptureResult? = null

    fun rawSizes(cameraId: String): List<String> {
        val ch = manager.getCameraCharacteristics(cameraId)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        return map.getOutputSizes(ImageFormat.RAW_SENSOR)
            ?.map { "${it.width}x${it.height}" }
            ?: emptyList()
    }

    fun capture(cameraId: String, onDone: (Result<Shot>) -> Unit) {
        try {
            val ch = manager.getCameraCharacteristics(cameraId)
            val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: throw IllegalStateException("no stream configuration map")
            val sizes = map.getOutputSizes(ImageFormat.RAW_SENSOR)
                ?: throw IllegalStateException("this camera has no RAW_SENSOR output")
            val size = sizes.maxByOrNull { it.width.toLong() * it.height }
                ?: throw IllegalStateException("no raw size")
            val cfa = ch.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) ?: 0

            val t = HandlerThread("raw-camera").also { it.start() }
            thread = t
            val h = Handler(t.looper)
            val r = ImageReader.newInstance(size.width, size.height, ImageFormat.RAW_SENSOR, 2)
            reader = r

            r.setOnImageAvailableListener({ ir ->
                val image = ir.acquireNextImage() ?: return@setOnImageAvailableListener
                try {
                    val result = pendingResult
                    val dng = File(
                        ctx.getExternalFilesDir(null) ?: ctx.filesDir,
                        "bayer_${System.currentTimeMillis()}.dng"
                    )
                    val raw = File(ctx.cacheDir, "camera2_${size.width}x${size.height}.raw")
                    copyPlane(image, raw)
                    if (result != null) {
                        DngCreator(ch, result).use { dc ->
                            FileOutputStream(dng).use { out -> dc.writeImage(out, image) }
                        }
                    }
                    onDone(Result.success(Shot(dng, raw, size.width, size.height, cfa, patternOf(cfa))))
                } catch (e: Throwable) {
                    onDone(Result.failure(e))
                } finally {
                    image.close()
                    close()
                }
            }, h)

            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    device = cam
                    try {
                        cam.createCaptureSession(
                            listOf(r.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    try {
                                        val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE)
                                        req.addTarget(r.surface)
                                        req.set(
                                            CaptureRequest.CONTROL_AF_MODE,
                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                        )
                                        session.capture(
                                            req.build(),
                                            object : CameraCaptureSession.CaptureCallback() {
                                                override fun onCaptureCompleted(
                                                    s: CameraCaptureSession,
                                                    request: CaptureRequest,
                                                    result: TotalCaptureResult
                                                ) {
                                                    pendingResult = result
                                                }
                                            },
                                            h
                                        )
                                    } catch (e: Throwable) {
                                        onDone(Result.failure(e))
                                        close()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    onDone(Result.failure(IllegalStateException("capture session failed")))
                                    close()
                                }
                            },
                            h
                        )
                    } catch (e: Throwable) {
                        onDone(Result.failure(e))
                        close()
                    }
                }

                override fun onDisconnected(cam: CameraDevice) {
                    onDone(Result.failure(IllegalStateException("camera disconnected")))
                    close()
                }

                override fun onError(cam: CameraDevice, error: Int) {
                    onDone(Result.failure(IllegalStateException("camera error $error")))
                    close()
                }
            }, h)
        } catch (e: Throwable) {
            onDone(Result.failure(e))
            close()
        }
    }

    private fun patternOf(cfa: Int): String = when (cfa) {
        0 -> "RGGB"
        1 -> "GRBG"
        2 -> "GBRG"
        else -> "BGGR"
    }

    private fun copyPlane(image: Image, dst: File) {
        val plane = image.planes[0]
        val buf = plane.buffer
        val rowStride = plane.rowStride
        val rowBytes = image.width * 2
        val out = ByteArray(rowStride * image.height)
        buf.get(out, 0, minOf(buf.remaining(), out.size))
        dst.outputStream().use { o ->
            for (y in 0 until image.height) {
                o.write(out, y * rowStride, minOf(rowBytes, rowStride))
            }
        }
    }

    fun close() {
        runCatching { reader?.close() }
        runCatching { device?.close() }
        runCatching { thread?.quitSafely() }
        reader = null
        device = null
        thread = null
    }
}
