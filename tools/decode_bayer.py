#!/usr/bin/env python3
"""Decode a packed or unpacked Bayer .raw file to a PNG preview.

Usage:
    python3 decode_bayer.py <file.raw> <width> <height> <fourcc> [stride] [out.png]

fourcc: BA81 (8-bit), BG10/BG12 (16-bit words), pBAA/pGAA/pRAA/pgAA (packed 10),
        pBCC/pGCC/pRCC/pgCC (packed 12), RAW16 (16-bit words).

Packed tags are one contiguous little-endian bit stream per row: pixel i starts
at bit i*bits. They are NOT 5-byte MIPI CSI-2 groups.

Pattern note: pBAA is tagged BGGR, but the BYRP output on SM-A266B is GRBG
because its stream has a 1-row vertical offset. pBAA is therefore decoded as
GRBG here. Use the pattern argument if you need to override it.

The preview is a half-size 2x2 block average with black point, grey-world white
balance, gamma + S-curve, and saturation boost. It is for checking the frame.
"""
import re
import sys

import numpy as np
from PIL import Image

PATTERN = {
    "BA81": "BGGR", "BG10": "BGGR", "BG12": "BGGR",
    "pBAA": "GRBG", "pBCC": "BGGR",  # BYRP pBAA has a 1-row offset from BGGR
    "pGAA": "GBRG", "pGCC": "GBRG", "pRAA": "RGGB", "pRCC": "RGGB",
    "pgAA": "GRBG", "pgCC": "GRBG", "RAW16": "RGGB",
}
BITS = {
    "BA81": 8, "GREY": 8, "BG10": 10, "BG12": 12, "Y10": 10, "RAW16": 16,
    "pBAA": 10, "pGAA": 10, "pRAA": 10, "pgAA": 10,
    "pBCC": 12, "pGCC": 12, "pRCC": 12, "pgCC": 12,
}


def unpack_packed(buf, width, height, stride, bits):
    """Unpack a contiguous little-endian bit stream (pixel i at bit i*bits)."""
    out = np.zeros((height, width), dtype=np.uint16)
    row_bytes = stride
    for y in range(height):
        row = buf[y * row_bytes:(y + 1) * row_bytes]
        if len(row) < row_bytes:
            break
        bits_arr = np.unpackbits(np.frombuffer(row, dtype=np.uint8), bitorder="little")
        need = width * bits
        if len(bits_arr) < need:
            continue
        vals = np.zeros(width, dtype=np.uint16)
        for b in range(bits):
            vals |= bits_arr[b:need:bits].astype(np.uint16) << b
        out[y] = vals
    return out


def load(path, width, height, fourcc, stride=0):
    buf = np.fromfile(path, dtype=np.uint8)
    bits = BITS.get(fourcc, 10)
    packed = fourcc[:1] in ("p", "o")
    if stride <= 0:
        if bits == 8:
            min_row = width
        elif not packed:
            min_row = width * 2
        else:
            min_row = (width * bits + 7) // 8
        # Prefer the file's own row layout (for example 5120 for 4080x3060 pBAA).
        if height > 0 and buf.size % height == 0 and buf.size // height >= min_row:
            stride = buf.size // height
        elif bits == 8:
            stride = width
        elif not packed:
            stride = width * 2
        else:
            stride = (min_row + 127) // 128 * 128
    if bits == 8:
        data = buf[:stride * height].reshape(height, stride)[:, :width].astype(np.uint16)
    elif not packed:
        data = buf[:stride * height].reshape(height, stride // 2, 2)
        data = (data[:, :, 0].astype(np.uint16) | (data[:, :, 1].astype(np.uint16) << 8))
        data = data[:, :width]
    else:
        data = unpack_packed(buf, width, height, stride, bits)
    return data, stride, bits


def to_rgb(data, pattern):
    h, w = data.shape
    h2, w2 = h // 2, w // 2
    d = data[:h2 * 2, :w2 * 2].astype(np.float32)
    ch = {"R": [], "G": [], "B": []}
    for dy in (0, 1):
        for dx in (0, 1):
            c = pattern[(dy * 2 + dx) % 4] if len(pattern) == 4 else "G"
            ch[c].append(d[dy::2, dx::2])
    r = np.mean(ch["R"], axis=0) if ch["R"] else np.zeros((h2, w2), np.float32)
    g = np.mean(ch["G"], axis=0) if ch["G"] else np.zeros((h2, w2), np.float32)
    b = np.mean(ch["B"], axis=0) if ch["B"] else np.zeros((h2, w2), np.float32)
    rgb = np.stack([r, g, b], axis=-1)
    # Grey-world white balance.
    means = rgb.mean(axis=(0, 1))
    rgb *= means.mean() / np.maximum(means, 1e-6)
    # Black point, white clip, gamma blended with a gentle S-curve.
    lo = float(np.percentile(rgb, 0.2))
    rgb = np.maximum(rgb - lo, 0.0)
    hi = max(float(np.percentile(rgb, 99.5)), 1.0)
    x = np.clip(rgb / hi, 0.0, 1.0)
    gamma = np.power(x, 1.0 / 2.2)
    smooth = x * x * (3.0 - 2.0 * x)
    rgb = 0.5 * gamma + 0.5 * smooth
    # Saturation boost.
    luma = rgb @ np.array([0.299, 0.587, 0.114], np.float32)
    rgb = luma[..., None] + (rgb - luma[..., None]) * 1.5
    return (np.clip(rgb, 0.0, 1.0) * 255).astype(np.uint8)


def main():
    if len(sys.argv) < 5:
        # Try to read width, height, and fourcc from a hook frame file name
        # such as frame_0_4080x3060_c0_41414270.raw.
        path = sys.argv[1]
        m = re.search(r"frame_\d+_(\d+)x(\d+)_c\d+_([0-9a-fA-F]+)\.raw", path)
        if m:
            w = int(m.group(1))
            h = int(m.group(2))
            hexstr = m.group(3)
            try:
                fourcc = bytes.fromhex(hexstr)[::-1].decode("ascii")
            except Exception:
                fourcc = "pBAA"
            stride = 0
            out = "preview.png"
            if len(sys.argv) >= 3 and sys.argv[2].isdigit():
                stride = int(sys.argv[2])
                if len(sys.argv) >= 4:
                    out = sys.argv[3]
            elif len(sys.argv) >= 3:
                out = sys.argv[2]
            print(f"parsed from file name: {w}x{h} {fourcc}")
        else:
            print(__doc__)
            return 2
    else:
        path, w, h, fourcc = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]
        stride = int(sys.argv[5]) if len(sys.argv) > 5 else 0
        out = sys.argv[6] if len(sys.argv) > 6 else "preview.png"
    data, stride, bits = load(path, w, h, fourcc, stride)
    print(f"loaded {path}: {w}x{h} {fourcc} {bits}-bit stride {stride}")
    print(f"values min {data.min()} max {data.max()} mean {data.mean():.1f}")
    rgb = to_rgb(data, PATTERN.get(fourcc, "BGGR"))
    Image.fromarray(rgb).save(out)
    print("wrote", out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
