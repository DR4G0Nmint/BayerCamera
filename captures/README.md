# Bayer capture (manual hook test)

`bayer_4080x3060_10bit_pBAA_BGGR.raw` is one frame copied from the camera HAL
(`DeviceNode::dequeueImage`) with the hook in `tools/hook/`. Bayer compression was
turned off for the test, so the frame is linear (no SBWC). The file name keeps the
old `pBAA_BGGR` tag name; the actual buffer phase is GRBG (see below).

| Item | Value |
|---|---|
| Pixels | 4080 x 3060 |
| Format | `pBAA` tag, BYRP linear packed 10-bit Bayer |
| Colour filter | **GRBG** (not BGGR; 1-row offset from the tag phase) |
| Row stride | 5120 bytes (5100 data bytes + 20 padding) |
| File size | 15,667,200 bytes = 3060 x 5120 |
| Bit packing | contiguous LSB-first bit stream per row: pixel `i` is bits `[10*i, 10*i+10)`; **not** 5-byte MIPI groups |
| Values | min 30, max 979, mean 187.7 (black level about 64) |

Why GRBG: the `pBAA` tag names MIPI `SBGGR10P` (BGGR), but the BYRP stream
starts one row lower than the tag phase. That 1-row vertical offset changes the
2x2 pattern from BGGR to GRBG. Decode with GRBG. In OpenCV the name is inverted:
`cv2.COLOR_BayerGB2BGR` is the GRBG demosaic.

Decode to a preview:

```
cd captures
python3 run.py        # writes bayer_preview.jpg (1020 x 765)
```

`run.py` unpacks the contiguous 40-bit little-endian stream, demosaics as GRBG,
subtracts a black point, applies grey-world white balance, clips at the 99.5%
white point, blends gamma 1/2.2 with a smoothstep S-curve, and boosts saturation
1.5x. `bayer_preview.jpg` shows the real colours: blue striped cloth, red/pink/
green floral wall, warm skin tone. It is not color-calibrated. The raw frame has
no lens shading correction, so a full camera pipeline would still need lens
shading, AWB, and a color matrix.

An earlier preview looked grey/sepia because it demosaiced GRBG as BGGR. That
split green into equal fake red and fake blue, so red and blue cancelled out.
It was not caused by grey-world white balance.

The phone has normal state now: hook removed, stock provider running from init.
