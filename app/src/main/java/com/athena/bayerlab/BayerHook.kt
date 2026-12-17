package com.athena.bayerlab

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs the read-only HAL hook from the app with root.
 * Stops the stock provider, starts the hooked provider, opens a short camera
 * stream so the HAL receives Bayer frames, copies one frame, then always
 * removes the mount and starts the stock provider again.
 */
object BayerHook {

    data class Outcome(
        val info: BayerRaw.Info,
        val fourcc: String,
        val restore: String,
        val saved: String?
    )

    private const val TOOL = "/data/local/tmp/bayer_hook.so"
    private const val DIR = "/data/local/tmp/bayer_hook"
    private const val MOUNT = "/vendor/lib64/hw/android.hardware.renderscript@1.0-impl.so"
    private const val SERVICE = "sec-camera-provider"
    private const val PROVIDER = "/vendor/bin/hw/vendor.samsung.hardware.camera.provider-service_64"

    fun capture(ctx: Context, cameraId: String = "0", format: CaptureFormat = CaptureFormat.DNG, onProgress: (String) -> Unit): Result<Outcome> {
        if (!Shell.hasRoot()) {
            return Result.failure(IllegalStateException("Root is not granted. Give BayerLab root in BakaSU first."))
        }
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return Result.failure(IllegalStateException("Camera permission is needed to start the stream."))
        }

        var touched = false
        var restoreLog = ""
        var hookLog = ""
        var outcome: Outcome? = null
        var error: Throwable? = null

        try {
            onProgress("Copying hook")
            val so = File(ctx.cacheDir, "bayer_hook.so")
            ctx.assets.open("bayer_hook.so").use { input ->
                so.outputStream().use { output -> input.copyTo(output) }
            }
            so.setReadable(true, false)
            rootOrThrow("mkdir -p $DIR && chmod 777 $DIR && rm -f $DIR/*")
            rootOrThrow("cp '${so.absolutePath}' $TOOL && chmod 644 $TOOL")

            rootOrThrow("setprop ctl.stop $SERVICE")
            touched = true
            waitFor(900) { Shell.root("getprop init.svc.$SERVICE").text.trim() == "stopped" }
            rootOrThrow("mount --bind $TOOL $MOUNT")
            val start =
                "setsid /system/bin/env LD_PRELOAD=$MOUNT BAYER_HOOK_DIR=$DIR $PROVIDER " +
                    "</dev/null >$DIR/provider.out 2>&1 &"
            rootOrThrow(start)
            waitFor(1200) {
                Shell.root("pidof vendor.samsung.hardware.camera.provider-service_64").text.trim().isNotEmpty()
            }
            Thread.sleep(180)

            onProgress("Starting camera stream")
            val findFrame = {
                Shell.root("ls $DIR/frame_*.raw 2>/dev/null").text
                    .lines().map { it.trim() }.firstOrNull { it.endsWith(".raw") }
            }
            val wake = wakeCamera(ctx, cameraId, 3500, findFrame)
            val meta = wake.first
            hookLog = Shell.root("cat $DIR/hook.log 2>/dev/null").text
            val path = wake.second
                ?: throw IllegalStateException(
                    "No Bayer frame was written. Hook log:\n${hookLog.takeLast(1200)}"
                )

            val name = File(path).name
            val match = Regex("frame_\\d+_(\\d+)x(\\d+)_c\\d+_([0-9a-fA-F]+)\\.raw").find(name)
                ?: throw IllegalStateException("Unexpected frame name: $name")
            val w = match.groupValues[1].toInt()
            val h = match.groupValues[2].toInt()
            // The name holds the 32-bit tag as big-endian hex (41414270 for
            // pBAA), so the four bytes are in reverse order.
            val fourcc = match.groupValues[3].chunked(2).reversed()
                .map { it.toInt(16).toChar() }
                .joinToString("")

            val dest = File(ctx.cacheDir, "hook_capture.raw")
            dest.delete()
            rootOrThrow("cp '$path' '${dest.absolutePath}' && chmod 644 '${dest.absolutePath}'")
            if (!dest.exists() || dest.length() < 1000) {
                throw IllegalStateException("Could not copy the frame to app cache.")
            }
            val info = BayerRaw.decode(dest, w, h, fourcc, 0, meta = meta)
            val saved = saveArtifact(ctx, dest, w, h, fourcc, info.pattern, format, meta)
            outcome = Outcome(info, fourcc, "", saved)
        } catch (e: Throwable) {
            error = e
        } finally {
            if (touched) {
                onProgress("Restoring camera")
                restoreLog = restore()
            }
            Shell.root("rm -rf $DIR $TOOL")
        }

        val done = outcome
        if (done != null) {
            return Result.success(done.copy(restore = restoreLog))
        }
        val msg = buildString {
            append(error?.message ?: "Capture failed")
            if (restoreLog.isNotBlank()) append("\nRestore: ").append(restoreLog)
            if (hookLog.isNotBlank()) append("\nHook log:\n").append(hookLog.takeLast(1000))
        }
        return Result.failure(IllegalStateException(msg))
    }

    /** Saves the captured Bayer frame in the selected format. */
    private fun saveArtifact(
        ctx: Context,
        raw: File,
        width: Int,
        height: Int,
        fourcc: String,
        pattern: String,
        format: CaptureFormat,
        meta: CaptureMeta?
    ): String? = runCatching {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        when (format) {
            CaptureFormat.RAW -> {
                val name = "BAYER_${stamp}.raw"
                saveMedia(ctx, raw, name, format.mime, "Download/BayerLab", false)
            }
            CaptureFormat.BAYER -> {
                val pgm = File(ctx.cacheDir, "hook_capture.pgm")
                BayerRaw.writePgm(raw, pgm, width, height, fourcc, 0)
                val name = "BAYER_${stamp}.pgm"
                val path = saveMedia(ctx, pgm, name, format.mime, "Download/BayerLab", false)
                pgm.delete()
                path
            }
            CaptureFormat.DNG -> {
                val dng = File(ctx.cacheDir, "hook_capture.dng")
                BayerRaw.writeDng(raw, dng, width, height, fourcc, 0, pattern, meta)
                val name = "BAYER_${stamp}.dng"
                val path = saveMedia(ctx, dng, name, format.mime, "Pictures/BayerLab", true)
                dng.delete()
                path
            }
            else -> throw IllegalArgumentException("Unsupported hook format: ${format.label}")
        }
    }.getOrNull()

    private fun saveMedia(
        ctx: Context,
        file: File,
        name: String,
        mime: String,
        relative: String,
        images: Boolean
    ): String {
        val collection = if (images) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(collection, values)
            ?: throw IllegalStateException("Could not create gallery entry")
        resolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        } ?: throw IllegalStateException("No output stream for gallery entry")
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return "$relative/$name"
    }

    private fun rootOrThrow(cmd: String) {
        val r = Shell.root(cmd)
        if (!r.ok) {
            throw IllegalStateException("Root command failed: $cmd\n${r.text.trim().take(500)}")
        }
    }

    private fun restore(): String {
        val text = StringBuilder()
        Shell.root("kill \$(pidof vendor.samsung.hardware.camera.provider-service_64) 2>/dev/null")
        waitFor(600) {
            Shell.root("pidof vendor.samsung.hardware.camera.provider-service_64").text.trim().isEmpty()
        }
        val umount = Shell.root("umount $MOUNT 2>/dev/null || umount -l $MOUNT 2>/dev/null")
        text.append("umount=").append(if (umount.ok) "ok" else umount.text.trim().ifBlank { "failed" })
        val mounts = Shell.root("mount | grep -c renderscript")
        text.append(" mounts=").append(mounts.text.trim().ifBlank { "?" }).append('\n')
        Shell.root("setprop ctl.start $SERVICE")
        waitFor(1200) { Shell.root("getprop init.svc.$SERVICE").text.trim() == "running" }
        val svc = Shell.root("getprop init.svc.$SERVICE")
        text.append("provider=").append(svc.text.trim().ifBlank { "unknown" })
        return text.toString().trim()
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
    }

    private fun matrixOf(t: ColorSpaceTransform?): FloatArray? {
        if (t == null) return null
        return runCatching {
            val out = FloatArray(9)
            for (row in 0..2) {
                for (col in 0..2) {
                    val r = t.getElement(col, row)
                    if (r.denominator == 0) return null
                    out[row * 3 + col] = r.numerator.toFloat() / r.denominator
                }
            }
            out
        }.getOrNull()
    }

    // Linear sRGB from CIE XYZ (D65).
    private val xyzToSrgb = floatArrayOf(
        3.2404542f, -1.5371385f, -0.4985314f,
        -0.9692660f, 1.8760108f, 0.0415560f,
        0.0556434f, -0.2040259f, 1.0572252f
    )

    private fun mat3Mul(a: FloatArray, b: FloatArray): FloatArray {
        val out = FloatArray(9)
        for (row in 0..2) for (col in 0..2) {
            out[row * 3 + col] =
                a[row * 3] * b[col] +
                a[row * 3 + 1] * b[3 + col] +
                a[row * 3 + 2] * b[6 + col]
        }
        return out
    }

    private fun mat3Invert(m: FloatArray): FloatArray? {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-8f) return null
        val inv = 1f / det
        return floatArrayOf(
            (e * i - f * h) * inv, (c * h - b * i) * inv, (b * f - c * e) * inv,
            (f * g - d * i) * inv, (a * i - c * g) * inv, (c * d - a * f) * inv,
            (d * h - e * g) * inv, (b * g - a * h) * inv, (a * e - b * d) * inv
        )
    }

    /**
     * If static sensor colour transforms are missing, derive a DNG ColorMatrix1
     * from the HAL's per-frame sensor RGB -> linear sRGB transform.
     */
    private fun derivedColorMatrix(ccTransform: FloatArray?): FloatArray? {
        if (ccTransform == null) return null
        val inv = mat3Invert(ccTransform) ?: return null
        val out = mat3Mul(inv, xyzToSrgb)
        return if (out.all { it.isFinite() }) out else null
    }

    private fun buildMeta(ch: CameraCharacteristics, result: TotalCaptureResult?): CaptureMeta {
        val black = runCatching {
            ch.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { p ->
                intArrayOf(
                    p.getOffsetForIndex(0, 0),
                    p.getOffsetForIndex(1, 0),
                    p.getOffsetForIndex(0, 1),
                    p.getOffsetForIndex(1, 1)
                )
            }
        }.getOrNull()
        val neutral = runCatching {
            result?.get(CaptureResult.SENSOR_NEUTRAL_COLOR_POINT)?.let { pts ->
                if (pts.size >= 3 && pts.take(3).all { it.denominator != 0 }) {
                    val v = FloatArray(3) { i ->
                        pts[i].numerator.toFloat() / pts[i].denominator
                    }
                    if (v.all { it > 0.001f && it.isFinite() }) v else null
                } else null
            }
        }.getOrNull() ?: runCatching {
            result?.get(CaptureResult.COLOR_CORRECTION_GAINS)?.let { g ->
                val ge = (g.greenEven + g.greenOdd) / 2f
                if (g.red > 0f && ge > 0f && g.blue > 0f) {
                    val r = ge / g.red
                    val b = ge / g.blue
                    if (r > 0.001f && b > 0.001f && r.isFinite() && b.isFinite()) {
                        floatArrayOf(r, 1f, b)
                    } else null
                } else null
            }
        }.getOrNull()
        val ccTransform = matrixOf(result?.get(CaptureResult.COLOR_CORRECTION_TRANSFORM))
        return CaptureMeta(
            colorMatrix1 = matrixOf(ch.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1))
                ?: derivedColorMatrix(ccTransform),
            colorMatrix2 = matrixOf(ch.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2)),
            forwardMatrix1 = matrixOf(ch.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1)),
            forwardMatrix2 = matrixOf(ch.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2)),
            calibrationIlluminant1 = (ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1)?.toInt() ?: 21).let { if (it > 0) it else 21 },
            calibrationIlluminant2 = ch.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)?.toInt()?.takeIf { it > 0 },
            asShotNeutral = neutral,
            blackLevelPattern = black,
            whiteLevel = ch.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)
        )
    }

    /** Opens one short preview stream so the sensor sends Bayer frames to the HAL. */
    private fun wakeCamera(
        ctx: Context,
        cameraId: String,
        timeoutMs: Long,
        findFrame: () -> String?
    ): Pair<CaptureMeta?, String?> {
        val mgr = ctx.getSystemService(CameraManager::class.java)
        val id = cameraId.ifBlank { pickCameraId(ctx, false) }
        val ch = mgr.getCameraCharacteristics(id)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val size = map?.getOutputSizes(ImageFormat.JPEG)
            ?.minByOrNull { it.width.toLong() * it.height }
            ?: android.util.Size(640, 480)

        val thread = HandlerThread("bayer-hook-cam").also { it.start() }
        val handler = Handler(thread.looper)
        val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
        val opened = CountDownLatch(1)
        val configured = CountDownLatch(1)
        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        val resultRef = AtomicReference<TotalCaptureResult?>(null)
        var frame: String? = null
        var meta: CaptureMeta? = null

        try {
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    device = cam
                    opened.countDown()
                }

                override fun onDisconnected(cam: CameraDevice) {
                    cam.close()
                    opened.countDown()
                }

                override fun onError(cam: CameraDevice, error: Int) {
                    cam.close()
                    opened.countDown()
                }
            }, handler)
            if (!opened.await(3, TimeUnit.SECONDS)) {
                throw IllegalStateException("Camera did not open.")
            }
            val cam = device ?: throw IllegalStateException("Camera did not open.")
            val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            req.addTarget(reader.surface)
            req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            val captureCb = object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    s: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult
                ) {
                    resultRef.set(result)
                }
            }
            cam.createCaptureSession(
                listOf(reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        runCatching { s.setRepeatingRequest(req.build(), captureCb, handler) }
                        configured.countDown()
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        configured.countDown()
                    }
                },
                handler
            )
            if (!configured.await(3, TimeUnit.SECONDS)) {
                throw IllegalStateException("Camera stream did not start.")
            }
            val deadline = System.currentTimeMillis() + timeoutMs
            var frameSeenAt = 0L
            while (System.currentTimeMillis() < deadline) {
                if (frame == null) frame = findFrame()
                if (frame != null) {
                    if (resultRef.get() != null) break
                    val now = System.currentTimeMillis()
                    if (frameSeenAt == 0L) frameSeenAt = now
                    if (now - frameSeenAt > 350) break
                }
                Thread.sleep(50)
            }
            if (frame == null) frame = findFrame()
            meta = buildMeta(ch, resultRef.get())
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { reader.close() }
            runCatching { thread.quitSafely() }
        }
        return meta to frame
    }
}
