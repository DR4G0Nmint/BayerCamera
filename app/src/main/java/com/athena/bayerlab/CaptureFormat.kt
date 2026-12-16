package com.athena.bayerlab

/** Capture formats offered by the format button on the camera screen. */
enum class CaptureFormat(val label: String, val ext: String, val mime: String, val needsHook: Boolean) {
    RAW("RAW", "raw", "application/octet-stream", true),
    BAYER("BAYER", "pgm", "image/x-portable-graymap", true),
    DNG("DNG", "dng", "image/x-adobe-dng", true),
    PNG("PNG", "png", "image/png", false),
    JPG("JPG", "jpg", "image/jpeg", false),
    HEIC("HEIC", "heic", "image/heif", false)
}