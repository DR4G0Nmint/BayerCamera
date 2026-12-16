package com.athena.bayerlab

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/* ---------------- node models ---------------- */

data class V4l2Format(val fourcc: String, val desc: String, val sizes: List<String>)

data class V4l2Node(
    val dev: String,
    val driver: String,
    val card: String,
    val sysfs: String,
    val formats: List<V4l2Format>
) {
    val label: String get() = sysfs.ifBlank { card.ifBlank { dev } }
}

fun parseNodes(text: String): List<V4l2Node> {
    val nodes = mutableListOf<V4l2Node>()
    var cur: V4l2Node? = null
    var formats = mutableListOf<V4l2Format>()
    var fmt: V4l2Format? = null
    var sizes = mutableListOf<String>()

    fun flushFormat() {
        fmt?.let { formats.add(it.copy(sizes = sizes.toList())) }
        fmt = null
        sizes = mutableListOf()
    }

    fun flushNode() {
        flushFormat()
        cur?.let { nodes.add(it.copy(formats = formats.toList())) }
        cur = null
        formats = mutableListOf()
    }

    val head = Regex("^(/dev/video\\d+)\\s+driver=(\\S*)\\s+card=(.*?)\\s+sysfs=(.*)$")
    val f = Regex("^\\s{4}fmt\\s+(\\S+)\\s+(.*)$")
    val s = Regex("^\\s{8}(\\d+x\\d+|step .*)$")
    for (line in text.lines()) {
        val h = head.find(line)
        if (h != null) {
            flushNode()
            cur = V4l2Node(h.groupValues[1], h.groupValues[2], h.groupValues[3], h.groupValues[4], emptyList())
            continue
        }
        val fm = f.find(line)
        if (fm != null) {
            flushFormat()
            fmt = V4l2Format(fm.groupValues[1], fm.groupValues[2], emptyList())
            continue
        }
        val sm = s.find(line)
        if (sm != null && fmt != null) {
            val v = sm.groupValues[1].trim()
            if (v.length <= 24) sizes.add(v)
        }
    }
    flushNode()
    return nodes.sortedBy { if (it.sysfs.contains("exynos-is") || it.driver.contains("exynos-is")) 0 else 1 }
}

/* ---------------- diagnostics hub ---------------- */

@Composable
fun DiagnosticsScreen(onBack: () -> Unit, onRawFile: () -> Unit, onCamera2Raw: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var nodes by remember { mutableStateOf<List<V4l2Node>>(emptyList()) }
    var root by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var log by remember { mutableStateOf("") }
    var hookBusy by remember { mutableStateOf(false) }
    var hookStatus by remember { mutableStateOf("") }
    var hookInfo by remember { mutableStateOf<BayerRaw.Info?>(null) }
    var hookFourcc by remember { mutableStateOf("") }
    var hookRestore by remember { mutableStateOf("") }
    var hookSaved by remember { mutableStateOf("") }

    val rawAvailable = remember {
        runCatching {
            val cam = RawCamera(ctx)
            (0..3).any { cam.rawSizes(it.toString()).isNotEmpty() }
        }.getOrDefault(false)
    }

    fun scan() {
        if (busy) return
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) {
                val has = Shell.hasRoot()
                root = has
                if (!has) {
                    log = "Root is not granted. Give BayerLab root in BakaSU first."
                } else {
                    val tool = File(ctx.cacheDir, "bayer_cap")
                    runCatching {
                        ctx.assets.open("bayer_cap").use { i ->
                            tool.outputStream().use { o -> i.copyTo(o) }
                        }
                        tool.setExecutable(true)
                    }
                    Shell.installTool(tool)
                    val r = Shell.listNodes()
                    nodes = parseNodes(r.text)
                    log = if (nodes.isEmpty()) r.text.trim().take(1000) else ""
                }
            }
            busy = false
        }
    }

    fun captureHook() {
        if (hookBusy) return
        hookBusy = true
        hookStatus = "Starting hook"
        hookInfo = null
        hookFourcc = ""
        hookRestore = ""
        hookSaved = ""
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    BayerHook.capture(ctx, format = CaptureFormat.DNG) { msg ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post { hookStatus = msg }
                    }.getOrThrow()
                }
            }
            result.onSuccess {
                hookInfo = it.info
                hookFourcc = it.fourcc
                hookStatus = "Captured ${it.fourcc} frame"
                hookRestore = it.restore
                hookSaved = it.saved ?: ""
            }.onFailure {
                hookStatus = it.message ?: "Capture failed"
            }
            hookBusy = false
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OneUi.Screen)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                PageHeader("Diagnostics", onBack)
            }
            item {
                GroupCard {
                    UiRow(
                        icon = Icons.Image,
                        tint = OneUi.Blue,
                        title = "Camera2 RAW",
                        subtitle = if (rawAvailable) "DNG with the sensor Bayer plane"
                        else "Hidden: no camera lists RAW_SENSOR",
                        onClick = if (rawAvailable) onCamera2Raw else null
                    )
                    RowLine()
                    UiRow(
                        icon = Icons.Tune,
                        tint = OneUi.Green,
                        title = "Raw file viewer",
                        subtitle = "Decode a .raw file and save it as PGM",
                        onClick = onRawFile
                    )
                }
            }
            item {
                SectionTitle("Bayer hook (root)")
                GroupCard {
                    UiRow(
                        icon = Icons.Root,
                        tint = OneUi.Amber,
                        title = "Capture Bayer frame",
                        subtitle = "Stops the camera provider, loads the hook, saves one raw DNG, then restores stock state",
                        trailing = {
                            Button(
                                onClick = ::captureHook,
                                enabled = !hookBusy,
                                shape = RoundedCornerShape(22.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OneUi.Blue,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                            ) { Text(if (hookBusy) "Working" else "Capture", fontSize = 14.sp) }
                        }
                    )
                }
            }
            if (hookBusy) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = OneUi.Blue)
                        Spacer(Modifier.width(12.dp))
                        FeedbackText(hookStatus, fontSize = 13.sp)
                    }
                }
            } else if (hookStatus.isNotBlank()) {
                item {
                    if (hookStatus.contains('\n') || hookStatus.length > 140) LogCard(hookStatus)
                    else FeedbackText(hookStatus, fontSize = 13.sp)
                }
            }
            if (hookSaved.isNotBlank()) item { SubText("Saved: $hookSaved") }
            if (hookRestore.isNotBlank()) item { SubText("Restore: " + hookRestore.replace("\n", " · ")) }
            val hi = hookInfo
            if (hi != null) {
                item {
                    Image(
                        bitmap = hi.bitmap.asImageBitmap(),
                        contentDescription = "Hook Bayer preview",
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)),
                        contentScale = ContentScale.FillWidth
                    )
                }
                item {
                    GroupCard {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Stat("Frame", "${hi.width} x ${hi.height}")
                            Stat("Format", "${hookFourcc.trim()}  ·  ${hi.bits}-bit  ·  ${hi.pattern}")
                            Stat("Stride", "${hi.stride} bytes")
                            Stat("Values", "min ${hi.min}  max ${hi.max}  mean ${String.format("%.1f", hi.mean)}")
                        }
                    }
                }
            }
            if (hookStatus.isNotBlank() && hookSaved.isBlank() && !hookBusy &&
                hookStatus == "Captured $hookFourcc frame"
            ) {
                item { SubText("The preview could not be saved to the gallery.") }
            }
            item {
                SectionTitle("V4L2 nodes")
                GroupCard {
                    UiRow(
                        icon = Icons.Root,
                        tint = OneUi.Amber,
                        title = "Root scan",
                        subtitle = when (root) {
                            true -> "Root granted"
                            false -> "No root"
                            null -> "Not scanned"
                        },
                        trailing = {
                            Button(
                                onClick = ::scan,
                                enabled = !busy,
                                shape = RoundedCornerShape(22.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = OneUi.Blue,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                            ) { Text(if (nodes.isEmpty()) "Scan" else "Rescan", fontSize = 14.sp) }
                        }
                    )
                }
            }
            if (busy) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = OneUi.Blue)
                        Spacer(Modifier.width(12.dp))
                        SubText("Scanning nodes")
                    }
                }
            }
            if (log.isNotBlank()) {
                item { LogCard(log) }
            }
            if (nodes.isEmpty() && !busy && root == true) {
                item { SubText("No V4L2 nodes found.") }
            }
            items(nodes) { node -> NodeCard(node) }
            item {
                HintText("The node list is read-only. Direct capture is not offered here: opening a sensor node directly crashed the camera firmware.")
            }
        }
    }
}

@Composable
fun NodeCard(node: V4l2Node) {
    GroupCard {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (node.formats.any { it.fourcc.firstOrNull() in listOf('p', 'B', 'G', 'R', 'o') })
                                OneUi.Amber
                            else OneUi.Line
                        )
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    node.label.take(40),
                    color = OneUi.Text,
                    style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                node.dev + "  ·  " + node.driver,
                color = OneUi.Sub,
                fontSize = 13.sp
            )
            if (node.formats.isNotEmpty()) {
                Text(
                    node.formats.take(4).joinToString("  ") { it.fourcc.trim() },
                    color = OneUi.Sub,
                    fontSize = 13.sp
                )
            }
        }
    }
}

/* ---------------- raw file viewer ---------------- */

@Composable
fun RawFileScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<File?>(null) }
    var w by remember { mutableStateOf("4000") }
    var h by remember { mutableStateOf("3000") }
    var fourcc by remember { mutableStateOf("pBAA") }
    var stride by remember { mutableStateOf("0") }
    var info by remember { mutableStateOf<BayerRaw.Info?>(null) }
    var status by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val dest = File(ctx.cacheDir, "picked.raw")
                    ctx.contentResolver.openInputStream(uri)!!.use { i ->
                        dest.outputStream().use { o -> i.copyTo(o) }
                    }
                    file = dest
                    name = uri.lastPathSegment ?: "raw"
                    status = "Loaded ${dest.length() / 1024} KB"
                }.onFailure { status = "open failed: ${it.message}" }
            }
        }
    }

    fun decode() {
        val f = file ?: return
        val wi = w.toIntOrNull() ?: return
        val hi = h.toIntOrNull() ?: return
        val st = stride.toIntOrNull() ?: 0
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { BayerRaw.decode(f, wi, hi, fourcc.trim(), st) }
                    .onSuccess { info = it; status = "Decoded" }
                    .onFailure { status = "decode failed: ${it.message}" }
            }
        }
    }

    fun savePgm() {
        val f = file ?: return
        val i = info ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val pgm = File(ctx.cacheDir, "view.pgm")
                    BayerRaw.writePgm(f, pgm, i.width, i.height, fourcc.trim(), i.stride)
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, "bayer_view.pgm")
                        put(MediaStore.Downloads.MIME_TYPE, "image/x-portable-graymap")
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/BayerLab")
                    }
                    val uri = ctx.contentResolver
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("no uri")
                    ctx.contentResolver.openOutputStream(uri)!!.use { out ->
                        pgm.inputStream().use { it.copyTo(out) }
                    }
                    note = "Saved Download/BayerLab/bayer_view.pgm"
                }.onFailure { note = "save failed: ${it.message}" }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OneUi.Screen)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHeader("Raw file", onBack)
        HintText("Pick a .raw file, give its size and format, and look at it.")
        GroupCard {
            UiRow(
                icon = Icons.Image,
                tint = OneUi.Blue,
                title = if (name.isBlank()) "Pick file" else name.take(32),
                subtitle = "Choose a raw file on the phone",
                onClick = { picker.launch(arrayOf("*/*")) }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RawField(w, { w = it }, "Width", Modifier.weight(1f))
            RawField(h, { h = it }, "Height", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RawField(fourcc, { fourcc = it }, "Fourcc", Modifier.weight(1f))
            RawField(stride, { stride = it }, "Stride (0 = auto)", Modifier.weight(1.4f))
        }
        Button(
            onClick = ::decode,
            enabled = file != null,
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            shape = RoundedCornerShape(27.dp),
            colors = ButtonDefaults.buttonColors(containerColor = OneUi.Blue, contentColor = Color.White)
        ) { Text("Decode", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        if (status.isNotBlank()) SubText(status)

        val i = info
        if (i != null) {
            Image(
                bitmap = i.bitmap.asImageBitmap(),
                contentDescription = "Raw preview",
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)),
                contentScale = ContentScale.FillWidth
            )
            GroupCard {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stat("Frame", "${i.width} x ${i.height}")
                    Stat("Format", "${fourcc.trim()}  ·  ${i.bits}-bit  ·  ${i.pattern}")
                    Stat("Stride", "${i.stride} bytes")
                    Stat("Values", "min ${i.min}  max ${i.max}  mean ${String.format("%.1f", i.mean)}")
                }
            }
            FilledTonalButton(
                onClick = ::savePgm,
                shape = RoundedCornerShape(27.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
            ) { Text("Save PGM to Download") }
            if (note.isNotBlank()) SubText(note)
        }
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
fun RawField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = OneUi.Blue,
            unfocusedBorderColor = OneUi.Line,
            focusedLabelColor = OneUi.Blue,
            unfocusedLabelColor = OneUi.Sub,
            focusedTextColor = OneUi.Text,
            unfocusedTextColor = OneUi.Text,
            cursorColor = OneUi.Blue
        ),
        modifier = modifier
    )
}

/* ---------------- Camera2 RAW ---------------- */

@Composable
fun Camera2RawScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cam = remember { RawCamera(ctx) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var shot by remember { mutableStateOf<RawCamera.Shot?>(null) }
    var info by remember { mutableStateOf<BayerRaw.Info?>(null) }
    var saved by remember { mutableStateOf("") }

    val rawCams = remember {
        (0..3).mapNotNull { id ->
            val s = runCatching { cam.rawSizes(id.toString()) }.getOrDefault(emptyList())
            if (s.isEmpty()) null else id.toString() to s
        }
    }
    val sizes = rawCams.firstOrNull()?.second ?: emptyList()
    val camId = rawCams.firstOrNull()?.first ?: "0"

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (!granted) status = "Camera permission denied" }

    fun shoot() {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        busy = true
        status = "Opening camera"
        cam.capture(camId) { res ->
            scope.launch {
                res.onSuccess { s ->
                    shot = s
                    status = "DNG written"
                    withContext(Dispatchers.IO) {
                        runCatching {
                            BayerRaw.decode(s.raw, s.width, s.height, "RAW16", s.width * 2, s.pattern)
                        }.onSuccess { info = it }
                            .onFailure { status = "decode failed: ${it.message}" }
                    }
                }.onFailure { status = "capture failed: ${it.message}" }
                busy = false
            }
        }
    }

    fun saveToDownload() {
        val s = shot ?: return
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, s.dng.name)
                        put(MediaStore.Downloads.MIME_TYPE, "image/x-adobe-dng")
                        put(MediaStore.Downloads.RELATIVE_PATH, "Download/BayerLab")
                    }
                    val uri = ctx.contentResolver
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("no uri")
                    ctx.contentResolver.openOutputStream(uri)!!.use { out ->
                        s.dng.inputStream().use { it.copyTo(out) }
                    }
                    saved = "Saved to Download/BayerLab/${s.dng.name}"
                }.onFailure { saved = "save failed: ${it.message}" }
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(OneUi.Screen)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageHeader("Camera2 RAW", onBack)
        HintText("The camera API hands over the sensor Bayer plane. The app writes it as a DNG and shows a preview.")
        Text(
            if (rawCams.isEmpty()) "No camera id lists a RAW_SENSOR size."
            else "Camera $camId raw sizes: " + sizes.take(4).joinToString(", "),
            color = OneUi.Sub,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        Button(
            onClick = ::shoot,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            shape = RoundedCornerShape(27.dp),
            colors = ButtonDefaults.buttonColors(containerColor = OneUi.Blue, contentColor = Color.White)
        ) { Text(if (busy) "Working" else "Take DNG", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = OneUi.Blue)
                Spacer(Modifier.width(12.dp))
                SubText(status)
            }
        } else if (status.isNotBlank()) {
            SubText(status)
        }

        val i = info
        if (i != null) {
            Image(
                bitmap = i.bitmap.asImageBitmap(),
                contentDescription = "Raw preview",
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)),
                contentScale = ContentScale.FillWidth
            )
            GroupCard {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stat("Frame", "${i.width} x ${i.height}")
                    Stat("Pattern", i.pattern)
                    Stat("Stride", "${i.stride} bytes")
                    Stat("Values", "min ${i.min}  max ${i.max}  mean ${String.format("%.1f", i.mean)}")
                }
            }
            FilledTonalButton(
                onClick = ::saveToDownload,
                shape = RoundedCornerShape(27.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)
            ) { Text("Save DNG to Download") }
            if (saved.isNotBlank()) SubText(saved)
        }
        Spacer(Modifier.height(10.dp))
    }
}

/* ---------------- shared small views ---------------- */

@Composable
fun Stat(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            modifier = Modifier.width(92.dp),
            color = OneUi.Sub,
            fontSize = 14.sp
        )
        Text(value, color = OneUi.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun LogCard(text: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(OneUi.Card)
            .heightIn(max = 260.dp)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text.takeLast(6000),
            fontFamily = FontFamily.Monospace,
            color = OneUi.Sub,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}
