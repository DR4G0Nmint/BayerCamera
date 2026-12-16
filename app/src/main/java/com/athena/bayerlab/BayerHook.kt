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
            Thread.sleep(600)
            rootOrThrow("mount --bind $TOOL $MOUNT")
            val start =
                "setsid /system/bin/env LD_PRELOAD=$MOUNT BAYER_HOOK_DIR=$DIR $PROVIDER " +
                    "</dev/null >$DIR/provider.out 2>&1 &"
            rootOrThrow(start)
            Thread.sleep(800)

            onProgress("Starting camera stream")
            wakeCamera(ctx, cameraId, 6000)

            onProgress("Reading frame")
            var framePath: String? = null
            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                val listing = Shell.root("ls $DIR/frame_*.raw 2>/dev/null").text
                framePath = listing.lines().map { it.trim() }.firstOrNull { it.endsWith(".raw") }
                if (framePath != null) break
                Thread.sleep(400)
            }
            hookLog = Shell.root("cat $DIR/hook.log 2>/dev/null").text
            val path = framePath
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
            val info = BayerRaw.decode(dest, w, h, fourcc, 0)
            val saved = saveArtifact(ctx, dest, w, h, fourcc, info.pattern, format)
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
        format: CaptureFormat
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
                BayerRaw.writeDng(raw, dng, width, height, fourcc, 0, pattern)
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
        Thread.sleep(400)
        val umount = Shell.root("umount $MOUNT 2>/dev/null || umount -l $MOUNT 2>/dev/null")
        text.append("umount=").append(if (umount.ok) "ok" else umount.text.trim().ifBlank { "failed" })
        val mounts = Shell.root("mount | grep -c renderscript")
        text.append(" mounts=").append(mounts.text.trim().ifBlank { "?" }).append('\n')
        Shell.root("setprop ctl.start $SERVICE")
        Thread.sleep(800)
        val svc = Shell.root("getprop init.svc.$SERVICE")
        text.append("provider=").append(svc.text.trim().ifBlank { "unknown" })
        return text.toString().trim()
    }

    /** Opens one short preview stream so the sensor sends Bayer frames to the HAL. */
    private fun wakeCamera(ctx: Context, cameraId: String, holdMs: Long) {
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
            if (!opened.await(4, TimeUnit.SECONDS)) {
                throw IllegalStateException("Camera did not open.")
            }
            val cam = device ?: throw IllegalStateException("Camera did not open.")
            val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            req.addTarget(reader.surface)
            req.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            cam.createCaptureSession(
                listOf(reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        session = s
                        runCatching { s.setRepeatingRequest(req.build(), null, handler) }
                        configured.countDown()
                    }

                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        configured.countDown()
                    }
                },
                handler
            )
            if (!configured.await(4, TimeUnit.SECONDS)) {
                throw IllegalStateException("Camera stream did not start.")
            }
            Thread.sleep(holdMs)
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            runCatching { reader.close() }
            runCatching { thread.quitSafely() }
        }
    }
}
