package com.athena.bayerlab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CameraScreen(onSettings: () -> Unit, flash: Boolean, onFlash: (Boolean) -> Unit) {
    val ctx = LocalContext.current

    var hasPermission by remember {
        mutableStateOf(
            ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permLauncher.launch(Manifest.permission.CAMERA)
    }

    val cameras = remember { cameraOptions(ctx) }
    val defaultCam = remember(cameras) {
        cameras.firstOrNull { it.id == "0" && it.zoom == 1f } ?: cameras.firstOrNull()
    }
    var cameraId by remember { mutableStateOf(defaultCam?.id ?: "0") }
    var zoom by remember { mutableStateOf(defaultCam?.zoom ?: 1f) }
    val currentFront = cameras.firstOrNull { it.id == cameraId }?.front ?: false
    val visibleCameras = cameras.filter { it.front == currentFront }
    var format by remember { mutableStateOf(CaptureFormat.DNG) }
    val currentFormat by rememberUpdatedState(format)
    val outFmt = if (format == CaptureFormat.HEIC) ImageFormat.HEIC else ImageFormat.JPEG
    var formatMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var thumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var lastUri by remember { mutableStateOf<Uri?>(null) }
    var restart by remember { mutableIntStateOf(0) }
    var previewReady by remember { mutableStateOf(false) }
    var controller by remember { mutableStateOf<CameraController?>(null) }
    val scope = rememberCoroutineScope()

    val lifecycleOwner = LocalLifecycleOwner.current

    fun shoot() {
        if (busy || !hasPermission) return
        if (format.needsHook) {
            busy = true
            status = "Preparing raw capture"
            val c = controller
            c?.close()
            controller = null
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        BayerHook.capture(ctx, cameraId, format) { msg ->
                            Handler(Looper.getMainLooper()).post { status = msg }
                        }.getOrThrow()
                    }
                }
                result.onSuccess { out ->
                    busy = false
                    status = if (out.saved != null) "Saved ${format.label} to ${out.saved}" else "Capture failed"
                    thumb = out.info.bitmap.asImageBitmap()
                }.onFailure { e ->
                    busy = false
                    status = e.message ?: "Capture failed"
                }
                restart++
            }
        } else {
            val c = controller
            if (c == null) {
                status = "Camera is not ready"
                return
            }
            busy = true
            status = ""
            c.flash = flash
            c.takePhoto(format)
        }
    }

    SideEffect {
        ShutterKey.onShutter = { shoot() }
    }
    DisposableEffect(Unit) {
        onDispose { ShutterKey.onShutter = null }
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.statusBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.statusBars()) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission && cameras.isNotEmpty()) {
            val texture = remember { TextureView(ctx) }
            var bufW by remember { mutableIntStateOf(1920) }
            var bufH by remember { mutableIntStateOf(1080) }

            DisposableEffect(cameraId, restart, outFmt) {
                previewReady = false
                val c = CameraController(ctx) { bmp, uri, err ->
                    busy = false
                    if (bmp != null) thumb = bmp
                    if (uri != null) {
                        lastUri = uri
                        status = "Saved ${currentFormat.label} to Pictures/BayerLab"
                    }
                    if (err != null) status = err
                }
                c.zoom = zoom
                controller = c
                val listener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        c.start(texture, cameraId, outFmt)
                        previewReady = true
                        applyTransform(texture, bufW, bufH, c.rotation, c.mirror)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                        applyTransform(texture, bufW, bufH, c.rotation, c.mirror)
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
                texture.surfaceTextureListener = listener
                val layout = android.view.View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    applyTransform(texture, bufW, bufH, c.rotation, c.mirror)
                }
                texture.addOnLayoutChangeListener(layout)
                val size = c.previewSize(cameraId)
                if (size.width > 0) {
                    bufW = size.width
                    bufH = size.height
                    texture.surfaceTexture?.setDefaultBufferSize(size.width, size.height)
                }
                if (texture.isAvailable) {
                    c.start(texture, cameraId, outFmt)
                    previewReady = true
                    applyTransform(texture, bufW, bufH, c.rotation, c.mirror)
                }
                val obs = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> c.close()
                        Lifecycle.Event.ON_START ->
                            if (texture.isAvailable) c.start(texture, cameraId, outFmt)
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(obs)
                    texture.removeOnLayoutChangeListener(layout)
                    texture.surfaceTextureListener = null
                    c.close()
                    if (controller === c) controller = null
                }
            }

            AndroidView(factory = { texture }, modifier = Modifier.fillMaxSize())
        } else if (!hasPermission) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Image, contentDescription = null, tint = OneUi.Sub, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(18.dp))
                Text("Camera access is needed", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "BayerLab needs the camera to show a preview and take photos.",
                    color = OneUi.Sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Text("Allow camera", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Image, contentDescription = null, tint = OneUi.Sub, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(18.dp))
                Text("No camera found", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text("This device does not expose a usable camera.", color = OneUi.Sub, fontSize = 14.sp)
            }
        }

        Box(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent)))
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(280.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0x99000000), Color(0xCC000000))
                    )
                )
        )

        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(top = 10.dp, start = 20.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0x55000000))
                        .clickable(enabled = !busy) { formatMenu = true }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                        .semantics { contentDescription = "Capture format ${format.label}" }
                ) {
                    Text(format.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                DropdownMenu(
                    expanded = formatMenu,
                    onDismissRequest = { formatMenu = false },
                    containerColor = OneUi.Card
                ) {
                    Text(
                        "Raw capture",
                        color = OneUi.Sub,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
                    )
                    CaptureFormat.entries.filter { it.needsHook }.forEach { f ->
                        DropdownMenuItem(
                            text = { Text(f.label, color = if (f == format) OneUi.Blue else OneUi.Text, fontSize = 14.sp) },
                            trailingIcon = if (f == format) {
                                { Icon(Icons.Check, contentDescription = null, tint = OneUi.Blue, modifier = Modifier.size(18.dp)) }
                            } else null,
                            onClick = {
                                format = f
                                formatMenu = false
                                status = ""
                            }
                        )
                    }
                    Text(
                        "Camera capture",
                        color = OneUi.Sub,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp)
                    )
                    CaptureFormat.entries.filter { !it.needsHook }.forEach { f ->
                        DropdownMenuItem(
                            text = { Text(f.label, color = if (f == format) OneUi.Blue else OneUi.Text, fontSize = 14.sp) },
                            trailingIcon = if (f == format) {
                                { Icon(Icons.Check, contentDescription = null, tint = OneUi.Blue, modifier = Modifier.size(18.dp)) }
                            } else null,
                            onClick = {
                                format = f
                                formatMenu = false
                                status = ""
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            RoundIconButton(
                icon = if (flash) Icons.FlashOn else Icons.FlashOff,
                description = if (flash) "Flash on" else "Flash off",
                tint = if (flash) OneUi.Amber else Color.White,
                onClick = {
                    onFlash(!flash)
                    controller?.flash = !flash
                }
            )
            Spacer(Modifier.size(12.dp))
            RoundIconButton(
                icon = Icons.Gear,
                description = "Settings",
                tint = Color.White,
                onClick = onSettings
            )
        }

        if (status.isNotBlank()) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .padding(top = 72.dp, start = 28.dp, end = 28.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color(0xCC1C1C1E))
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    FeedbackText(status.take(180), fontSize = 13.sp)
                }
            }
        }

        if (hasPermission && !previewReady) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp)
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                visibleCameras.forEach { cam ->
                    val sel = cam.id == cameraId && kotlin.math.abs(cam.zoom - zoom) < 0.01f
                    Box(
                        Modifier
                            .padding(horizontal = 4.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (sel) OneUi.Blue.copy(alpha = 0.85f) else Color(0x55000000))
                            .clickable(enabled = !busy) {
                                if (cam.id == cameraId) {
                                    if (kotlin.math.abs(cam.zoom - zoom) > 0.01f) {
                                        zoom = cam.zoom
                                        controller?.updateZoom(cam.zoom)
                                        status = ""
                                    }
                                } else {
                                    cameraId = cam.id
                                    zoom = cam.zoom
                                    status = ""
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .semantics { contentDescription = "Camera ${cam.label}" }
                    ) {
                        Text(
                            cam.label,
                            color = if (sel) Color.White else Color(0xCCFFFFFF),
                            fontSize = 13.sp,
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 42.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    Modifier
                        .size(58.dp)
                        .alpha(if (lastUri != null) 1f else 0.45f)
                        .clip(CircleShape)
                        .border(1.5.dp, Color(0x55FFFFFF), CircleShape)
                        .background(Color(0x33000000))
                        .clickable(enabled = lastUri != null) {
                            lastUri?.let { openPhoto(ctx, it) }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val t = thumb
                    if (t != null) {
                        Image(
                            bitmap = t,
                            contentDescription = "Last photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize().clip(CircleShape)
                        )
                    } else {
                        Icon(
                            Icons.Image,
                            contentDescription = "Gallery",
                            tint = Color(0xCCFFFFFF),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                ShutterButton(busy) { shoot() }

                RoundIconButton(
                    icon = Icons.Flip,
                    description = "Switch camera",
                    tint = Color.White,
                    size = 58,
                    enabled = !busy,
                    fill = Color(0x33000000),
                    onClick = {
                        val nextFront = !currentFront
                        val next = if (nextFront) {
                            cameras.firstOrNull { it.front }
                        } else {
                            cameras.firstOrNull { !it.front && it.id == "0" && it.zoom == 1f }
                                ?: cameras.firstOrNull { !it.front }
                        }
                        if (next != null) {
                            if (next.id == cameraId) {
                                zoom = next.zoom
                                controller?.updateZoom(next.zoom)
                            } else {
                                cameraId = next.id
                                zoom = next.zoom
                            }
                        }
                        status = ""
                    }
                )
            }
        }
    }
}

fun openPhoto(ctx: Context, uri: Uri) {
    runCatching {
        val mime = ctx.contentResolver.getType(uri) ?: "*/*"
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, "Open photo"))
    }
}

@Composable
fun RoundIconButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    size: Int = 48,
    fill: Color = Color(0x55000000),
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(if (enabled) fill else fill.copy(alpha = 0.35f))
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) tint else tint.copy(alpha = 0.45f),
            modifier = Modifier.size((size * 0.46f).dp)
        )
    }
}

@Composable
fun ShutterButton(busy: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(84.dp)
            .clip(CircleShape)
            .border(3.5.dp, Color.White, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(44.dp), strokeWidth = 3.dp, color = Color.White)
        } else {
            Box(
                Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}