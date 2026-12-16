import numpy as np
import cv2

W, H = 4080, 3060
path = "bayer_4080x3060_10bit_pBAA_BGGR.raw"

raw_bytes = np.fromfile(path, dtype=np.uint8)
expected_row_bytes = W * 5 // 4  # 5100 data bytes per row
row_stride = len(raw_bytes) // H  # 5120 bytes (5100 + 20 padding)

rows = raw_bytes[: H * row_stride].reshape(H, row_stride)[:, :expected_row_bytes]
g = rows.reshape(H, W // 4, 5).astype(np.uint16)

# Unpack the contiguous 40-bit little-endian 10-bit bit stream per row:
# pixel i occupies bits [10*i, 10*i+10). This is not a 5-byte MIPI group.
b0, b1, b2, b3, b4 = g[:, :, 0], g[:, :, 1], g[:, :, 2], g[:, :, 3], g[:, :, 4]
bayer10 = np.empty((H, W), dtype=np.uint16)
bayer10[:, 0::4] = ((b1 & 0x03) << 8) | b0
bayer10[:, 1::4] = ((b2 & 0x0F) << 6) | (b1 >> 2)
bayer10[:, 2::4] = ((b3 & 0x3F) << 4) | (b2 >> 4)
bayer10[:, 3::4] = (b4 << 2) | (b3 >> 6)

# The BYRP buffer phase is GRBG. OpenCV's name is inverted: COLOR_BayerGB2BGR
# is the GRBG demosaic. Using BGGR splits green into red and blue and makes
# the image look grey/sepia.
bgr = cv2.cvtColor(bayer10, cv2.COLOR_BayerGB2BGR).astype(np.float32)

# Linear tone map: anchor the black point, grey-world white balance, clip at
# the 99.5% white point, then blend gamma 1/2.2 with a smoothstep S-curve.
black = np.percentile(bgr, 0.2)
bgr = np.maximum(bgr - black, 0.0)
means = bgr.mean(axis=(0, 1))
bgr *= means.mean() / np.maximum(means, 1e-6)
white = max(float(np.percentile(bgr, 99.5)), 1.0)
x = np.clip(bgr / white, 0.0, 1.0)
gamma = np.power(x, 1.0 / 2.2)
smooth = x * x * (3.0 - 2.0 * x)
img = ((0.5 * gamma + 0.5 * smooth) * 255.0).astype(np.uint8)

# Gentle saturation boost (raw RGB has overlapping filters and no CCM).
hsv = cv2.cvtColor(img, cv2.COLOR_BGR2HSV).astype(np.float32)
hsv[:, :, 1] = np.clip(hsv[:, :, 1] * 1.5, 0, 255)
img = cv2.cvtColor(hsv.astype(np.uint8), cv2.COLOR_HSV2BGR)

preview = cv2.resize(img, (W // 4, H // 4), interpolation=cv2.INTER_AREA)
cv2.imwrite("bayer_preview.jpg", preview, [cv2.IMWRITE_JPEG_QUALITY, 92])
print(f"Saved bayer_preview.jpg ({preview.shape[1]}x{preview.shape[0]})")
