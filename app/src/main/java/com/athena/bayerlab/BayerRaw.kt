package com.athena.bayerlab

import android.graphics.Bitmap
import java.io.File
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** Camera metadata that tells a DNG viewer how to balance and colour the raw frame. */
data class CaptureMeta(
    val colorMatrix1: FloatArray? = null,
    val colorMatrix2: FloatArray? = null,
    val forwardMatrix1: FloatArray? = null,
    val forwardMatrix2: FloatArray? = null,
    val calibrationIlluminant1: Int = 21,
    val calibrationIlluminant2: Int? = null,
    val asShotNeutral: FloatArray? = null,
    val blackLevelPattern: IntArray? = null,
    val whiteLevel: Int? = null
)

/**
 * Decodes a raw Bayer buffer into a small preview bitmap and frame stats.
 * The demosaic is a 2x2 block average: enough to see the frame, not a full converter.
 */
object BayerRaw {

    data class Info(
        val width: Int,
        val height: Int,
        val stride: Int,
        val bits: Int,
        val pattern: String,
        val min: Int,
        val max: Int,
        val mean: Double,
        val bitmap: Bitmap,
        val sampleStep: Int
    )

    private val packedFourcc = setOf(
        "pBAA", "pGAA", "pRAA", "pgAA", "pBCC", "pGCC", "pRCC", "pgCC",
        "oGAA", "oBCC", "oRAA", "oRCC"
    )

    fun patternOf(fourcc: String): String = when (fourcc.trim()) {
        // pBAA is tagged BGGR, but the BYRP output starts one row lower, so
        // the real buffer phase is GRBG (1-row vertical offset).
        "pBAA" -> "GRBG"
        "BA81", "BG10", "BG12", "pBCC", "BYR2" -> "BGGR"
        "pGAA", "pGCC" -> "GBRG"
        "pRAA", "pRCC" -> "RGGB"
        "pgAA", "pgCC" -> "GRBG"
        else -> when (fourcc.trim().firstOrNull()) {
            'B' -> "BGGR"
            'G' -> "GRBG"
            'R' -> "RGGB"
            else -> "BGGR"
        }
    }

    fun bitsOf(fourcc: String): Int = when (fourcc.trim()) {
        "RAW16" -> 16
        "BA81", "GREY" -> 8
        "BG10", "Y10", "pBAA", "pGAA", "pRAA", "pgAA", "oGAA", "oRAA" -> 10
        "BG12", "pBCC", "pGCC", "pRCC", "pgCC", "oBCC", "oRCC" -> 12
        else -> 10
    }

    private fun isPacked(fourcc: String): Boolean =
        fourcc.trim() in packedFourcc

    private fun bytesPerLine(width: Int, bits: Int, packed: Boolean): Int {
        if (bits == 8) return width
        if (!packed) return width * 2
        val bytes = (width * bits + 7) / 8
        return (bytes + 127) / 128 * 128
    }

    /** Use the file's own row stride when it fits (for example 5120 for BYRP). */
    private fun inferStride(bytes: ByteArray, width: Int, height: Int, bits: Int, packed: Boolean): Int {
        val minRow = if (bits == 8) width else if (!packed) width * 2 else (width * bits + 7) / 8
        if (height > 0 && bytes.isNotEmpty() && bytes.size % height == 0) {
            val fileStride = bytes.size / height
            if (fileStride >= minRow) return fileStride
        }
        return bytesPerLine(width, bits, packed)
    }

    private fun valueAt(bytes: ByteArray, rowBytes: Int, bits: Int, packed: Boolean, x: Int, y: Int): Int {
        if (bits == 8) {
            val i = y * rowBytes + x
            return if (i < bytes.size) bytes[i].toInt() and 0xff else 0
        }
        if (!packed) {
            val i = y * rowBytes + x * 2
            return if (i + 1 < bytes.size)
                (bytes[i].toInt() and 0xff) or ((bytes[i + 1].toInt() and 0xff) shl 8)
            else 0
        }
        // Packed: one contiguous little-endian bit stream per row.
        // Pixel x starts at bit x*bits (not 5-byte MIPI groups).
        val bitPos = x.toLong() * bits
        val bytePos = y * rowBytes + (bitPos / 8).toInt()
        val shift = (bitPos % 8).toInt()
        if (bytePos < 0 || bytePos >= bytes.size) return 0
        var v = 0L
        for (k in 0 until 5) {
            val i = bytePos + k
            if (i < bytes.size) v = v or ((bytes[i].toLong() and 0xff) shl (8 * k))
        }
        return ((v ushr shift) and ((1L shl bits) - 1)).toInt()
    }

    fun decode(
        file: File,
        width: Int,
        height: Int,
        fourcc: String,
        stride: Int,
        patternOverride: String? = null,
        meta: CaptureMeta? = null
    ): Info {
        val bytes = file.readBytes()
        val bits = bitsOf(fourcc)
        val packed = isPacked(fourcc)
        val rowBytes = if (stride > 0) stride else inferStride(bytes, width, height, bits, packed)

        val step = max(1, ceil(max(width, height) / 1400.0).toInt())
        val outW = max(1, width / (2 * step))
        val outH = max(1, height / (2 * step))

        val pattern = patternOverride ?: patternOf(fourcc)
        fun colourAt(px: Int, py: Int): Int {
            val c = pattern[if ((py and 1) == 0) (px and 1) else 2 + (px and 1)]
            return when (c) {
                'R' -> 0
                'G' -> 1
                else -> 2
            }
        }

        val r = FloatArray(outW * outH)
        val g = FloatArray(outW * outH)
        val b = FloatArray(outW * outH)
        var mn = Int.MAX_VALUE
        var mx = 0
        var sum = 0.0
        var n = 0L

        var oy = 0
        var y = 0
        while (y + 1 < height && oy < outH) {
            var ox = 0
            var x = 0
            while (x + 1 < width && ox < outW) {
                val i = oy * outW + ox
                var sr = 0f
                var sg = 0f
                var sb = 0f
                var cr = 0
                var cg = 0
                var cb = 0
                for (dy in 0..1) {
                    for (dx in 0..1) {
                        val v = valueAt(bytes, rowBytes, bits, packed, x + dx, y + dy)
                        if (v < mn) mn = v
                        if (v > mx) mx = v
                        sum += v
                        n++
                        when (colourAt(x + dx, y + dy)) {
                            0 -> { sr += v; cr++ }
                            1 -> { sg += v; cg++ }
                            else -> { sb += v; cb++ }
                        }
                    }
                }
                r[i] = if (cr > 0) sr / cr else 0f
                g[i] = if (cg > 0) sg / cg else 0f
                b[i] = if (cb > 0) sb / cb else 0f
                ox++
                x += 2 * step
            }
            oy++
            y += 2 * step
        }

        // Use the camera's own white balance when it is available. Fall back to
        // grey-world only when the HAL gives no neutral colour point.
        fun meanOf(a: FloatArray) = if (a.isEmpty()) 1f else a.sum() / a.size
        val maxVal = ((1 shl bits) - 1).toFloat()
        val asn = meta?.asShotNeutral?.takeIf { a ->
            a.size == 3 && a.all { it > 0.001f && it.isFinite() }
        }
        if (asn != null) {
            val wr = asn[1] / asn[0]
            val wb = asn[1] / asn[2]
            for (i in r.indices) {
                r[i] = (r[i] * wr).coerceIn(0f, maxVal)
                g[i] = g[i].coerceIn(0f, maxVal)
                b[i] = (b[i] * wb).coerceIn(0f, maxVal)
            }
        } else {
            val mr = max(1f, meanOf(r))
            val mg = max(1f, meanOf(g))
            val mb = max(1f, meanOf(b))
            for (i in r.indices) {
                r[i] = (r[i] * (mg / mr)).coerceIn(0f, maxVal)
                g[i] = g[i].coerceIn(0f, maxVal)
                b[i] = (b[i] * (mg / mb)).coerceIn(0f, maxVal)
            }
        }
        val all = FloatArray(r.size + g.size + b.size)
        r.copyInto(all, 0)
        g.copyInto(all, r.size)
        b.copyInto(all, r.size + g.size)
        all.sort()
        fun pct(p: Double): Float = if (all.isEmpty()) 0f
        else all[((all.size - 1) * p).toInt().coerceIn(0, all.size - 1)]
        val black = pct(0.002)
        val white = max(black + 1f, pct(0.995))

        val px = IntArray(outW * outH)
        for (i in px.indices) {
            fun tone(v: Float): Float {
                val x = ((v - black) / (white - black)).coerceIn(0f, 1f)
                val gam = x.pow(1f / 2.2f)
                val s = x * x * (3f - 2f * x)
                return (0.5f * gam + 0.5f * s) * 255f
            }
            val rf = tone(r[i])
            val gf = tone(g[i])
            val bf = tone(b[i])
            val y = 0.299f * rf + 0.587f * gf + 0.114f * bf
            val rr = (y + (rf - y) * 1.5f).toInt().coerceIn(0, 255)
            val gg = (y + (gf - y) * 1.5f).toInt().coerceIn(0, 255)
            val bb = (y + (bf - y) * 1.5f).toInt().coerceIn(0, 255)
            px[i] = (0xff shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, outW, 0, 0, outW, outH)

        return Info(
            width = width,
            height = height,
            stride = rowBytes,
            bits = bits,
            pattern = pattern,
            min = if (mn == Int.MAX_VALUE) 0 else mn,
            max = mx,
            mean = if (n == 0L) 0.0 else sum / n,
            bitmap = bmp,
            sampleStep = step
        )
    }

    /** Writes the Bayer plane as an uncompressed 16-bit DNG the gallery can open. */
    fun writeDng(
        src: File,
        dst: File,
        width: Int,
        height: Int,
        fourcc: String,
        stride: Int,
        patternOverride: String? = null,
        meta: CaptureMeta? = null
    ) {
        val bytes = src.readBytes()
        val bits = bitsOf(fourcc)
        val packed = isPacked(fourcc)
        val rowBytes = if (stride > 0) stride else inferStride(bytes, width, height, bits, packed)
        val pattern = patternOverride ?: patternOf(fourcc)
        val cfa = ByteArray(4) { i ->
            when (pattern.getOrElse(i) { 'G' }) {
                'R' -> 0
                'G' -> 1
                else -> 2
            }.toByte()
        }
        val stripBytes = width.toLong() * height * 2
        if (stripBytes > Int.MAX_VALUE) throw IllegalArgumentException("Frame too large for DNG")

        data class Entry(val tag: Int, val type: Int, val count: Int, var data: ByteArray)

        fun le16(v: Int) = byteArrayOf((v and 0xff).toByte(), ((v shr 8) and 0xff).toByte())
        fun le32(v: Int) = byteArrayOf(
            (v and 0xff).toByte(), ((v shr 8) and 0xff).toByte(),
            ((v shr 16) and 0xff).toByte(), ((v shr 24) and 0xff).toByte()
        )
        fun ascii(s: String) = (s + "\u0000").toByteArray(Charsets.US_ASCII)
        fun rationals(values: FloatArray): ByteArray {
            val out = ByteArray(values.size * 8)
            val den = 1_000_000
            var p = 0
            for (v in values) {
                val num = (v * den).roundToInt()
                le32(num).copyInto(out, p); le32(den).copyInto(out, p + 4); p += 8
            }
            return out
        }

        val identity = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        val cm1 = meta?.colorMatrix1?.takeIf { it.size == 9 && it.all { v -> v.isFinite() } } ?: identity
        val cm2 = meta?.colorMatrix2?.takeIf { it.size == 9 && it.all { v -> v.isFinite() } }
        val asn = meta?.asShotNeutral?.takeIf { a ->
            a.size == 3 && a.all { v -> v > 0.001f && v.isFinite() }
        } ?: floatArrayOf(1f, 1f, 1f)
        val black = meta?.blackLevelPattern?.takeIf { it.size == 4 } ?: intArrayOf(64, 64, 64, 64)
        val white = meta?.whiteLevel?.takeIf { it > 0 } ?: ((1 shl bits) - 1)
        val entries = mutableListOf(
            Entry(254, 4, 1, le32(0)),                 // NewSubfileType
            Entry(256, 4, 1, le32(width)),              // ImageWidth
            Entry(257, 4, 1, le32(height)),             // ImageLength
            Entry(258, 3, 1, le16(16)),                 // BitsPerSample
            Entry(259, 3, 1, le16(1)),                  // Compression: none
            Entry(262, 3, 1, le16(32803)),              // CFA
            Entry(271, 2, 9, ascii("BayerLab")),        // Make
            Entry(272, 2, 14, ascii("Galaxy A26 5G")),  // Model
            Entry(273, 4, 1, le32(0)),                  // StripOffsets (filled below)
            Entry(274, 3, 1, le16(1)),                  // Orientation
            Entry(277, 3, 1, le16(1)),                  // SamplesPerPixel
            Entry(278, 4, 1, le32(height)),             // RowsPerStrip
            Entry(279, 4, 1, le32(stripBytes.toInt())), // StripByteCounts
            Entry(284, 3, 1, le16(1)),                  // PlanarConfiguration
            Entry(33421, 3, 2, le16(2) + le16(2)),      // CFARepeatPatternDim
            Entry(33422, 1, 4, cfa),                    // CFAPattern
            Entry(50706, 1, 4, byteArrayOf(1, 4, 0, 0)), // DNGVersion
            Entry(50707, 1, 4, byteArrayOf(1, 1, 0, 0)), // DNGBackwardVersion
            Entry(50708, 2, 13, ascii("BayerLab A26")),  // UniqueCameraModel
            Entry(50713, 3, 2, le16(2) + le16(2)),      // BlackLevelRepeatDim
            Entry(50714, 3, 4, le16(black[0]) + le16(black[1]) + le16(black[2]) + le16(black[3])), // BlackLevel
            Entry(50717, 3, 1, le16(white)),            // WhiteLevel
            Entry(50719, 4, 2, le32(0) + le32(0)),      // DefaultCropOrigin
            Entry(50720, 4, 2, le32(width) + le32(height)), // DefaultCropSize
            Entry(50721, 10, 9, rationals(cm1)),        // ColorMatrix1
            Entry(50728, 5, 3, rationals(asn)),         // AsShotNeutral
            Entry(50778, 3, 1, le16(meta?.calibrationIlluminant1 ?: 21)) // CalibrationIlluminant1
        )
        if (cm2 != null) entries.add(Entry(50722, 10, 9, rationals(cm2))) // ColorMatrix2
        meta?.forwardMatrix1?.takeIf { it.size == 9 && it.all { v -> v.isFinite() } }
            ?.let { entries.add(Entry(50733, 10, 9, rationals(it))) }     // ForwardMatrix1
        meta?.forwardMatrix2?.takeIf { it.size == 9 && it.all { v -> v.isFinite() } }
            ?.let { entries.add(Entry(50734, 10, 9, rationals(it))) }     // ForwardMatrix2
        if (cm2 != null && meta?.calibrationIlluminant2 != null) {
            entries.add(Entry(50779, 3, 1, le16(meta.calibrationIlluminant2))) // CalibrationIlluminant2
        }
        entries.sortBy { it.tag }

        val ifdSize = 2 + 12 * entries.size + 4
        var cursor = 8 + ifdSize
        val extraOffsets = HashMap<Int, Int>()
        for (e in entries) {
            if (e.data.size > 4) {
                extraOffsets[e.tag] = cursor
                cursor += (e.data.size + 1) and 1.inv()
            }
        }
        val pixelOffset = (cursor + 3) and 3.inv()
        entries.first { it.tag == 273 }.data = le32(pixelOffset)

        dst.outputStream().buffered().use { out ->
            out.write(byteArrayOf('I'.code.toByte(), 'I'.code.toByte()))
            out.write(le16(42))
            out.write(le32(8))
            out.write(le16(entries.size))
            for (e in entries) {
                out.write(le16(e.tag))
                out.write(le16(e.type))
                out.write(le32(e.count))
                if (e.data.size <= 4) {
                    out.write(e.data)
                    repeat(4 - e.data.size) { out.write(0) }
                } else {
                    out.write(le32(extraOffsets[e.tag]!!))
                }
            }
            out.write(le32(0))
            for (e in entries) {
                if (e.data.size > 4) {
                    out.write(e.data)
                    if ((e.data.size and 1) == 1) out.write(0)
                }
            }
            var written = 8 + ifdSize + (cursor - (8 + ifdSize))
            while (written < pixelOffset) { out.write(0); written++ }

            val mask = (1 shl bits) - 1
            val row = ByteArray(width * 2)
            for (y in 0 until height) {
                val rowBase = y * rowBytes
                if (packed) {
                    var bp = rowBase
                    var acc = 0L
                    var accBits = 0
                    val maskL = mask.toLong()
                    for (x in 0 until width) {
                        while (accBits < bits) {
                            val b = if (bp < bytes.size) bytes[bp].toLong() and 0xff else 0L
                            acc = acc or (b shl accBits)
                            accBits += 8
                            bp++
                        }
                        val v = (acc and maskL).toInt()
                        acc = acc ushr bits
                        accBits -= bits
                        row[x * 2] = (v and 0xff).toByte()
                        row[x * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    }
                } else {
                    for (x in 0 until width) {
                        val v = valueAt(bytes, rowBytes, bits, false, x, y)
                        row[x * 2] = (v and 0xff).toByte()
                        row[x * 2 + 1] = ((v shr 8) and 0xff).toByte()
                    }
                }
                out.write(row)
            }
        }
    }

    /** Writes a 16-bit PGM of the Bayer plane, which many desktop viewers open. */
    fun writePgm(src: File, dst: File, width: Int, height: Int, fourcc: String, stride: Int) {
        val bytes = src.readBytes()
        val bits = bitsOf(fourcc)
        val packed = isPacked(fourcc)
        val rowBytes = if (stride > 0) stride else inferStride(bytes, width, height, bits, packed)
        dst.outputStream().buffered().use { out ->
            out.write("P5\n$width $height\n65535\n".toByteArray())
            val row = ByteArray(width * 2)
            val mask = (1 shl bits) - 1
            for (y in 0 until height) {
                val rowBase = y * rowBytes
                if (packed) {
                    var bp = rowBase
                    var acc = 0L
                    var accBits = 0
                    val maskL = mask.toLong()
                    for (x in 0 until width) {
                        while (accBits < bits) {
                            val b = if (bp < bytes.size) bytes[bp].toLong() and 0xff else 0L
                            acc = acc or (b shl accBits)
                            accBits += 8
                            bp++
                        }
                        val v = ((acc and maskL).toInt()) shl (if (bits == 8) 8 else 0)
                        acc = acc ushr bits
                        accBits -= bits
                        row[x * 2] = (v shr 8).toByte()
                        row[x * 2 + 1] = (v and 0xff).toByte()
                    }
                } else {
                    for (x in 0 until width) {
                        var v = valueAt(bytes, rowBytes, bits, false, x, y)
                        if (bits == 8) v *= 257
                        row[x * 2] = (v shr 8).toByte()
                        row[x * 2 + 1] = (v and 0xff).toByte()
                    }
                }
                out.write(row)
            }
        }
    }
}
