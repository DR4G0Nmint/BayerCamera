# Getting raw (Bayer) files off the phone

This page gives three ways to get Bayer data from a Galaxy A26 5G (SM-A266B,
Exynos 1380, `camera.s5e8835.so`) with a temporary root shell. Path A needs no root.
Paths B and C need root.

The steps were tried on a real SM-A266B in December 2026. The results are in the
last section. Read that section before you start: two of the three paths did not
work on the retail build.

## Methods at a glance (SM-A266B, December 2026)

| Method | What it tries to get | Root | Result | Safe? |
|---|---|---|---|---|
| A: Camera2 `RAW_SENSOR` (DNG) | Bayer values through the Android camera API. | No | Not available. The camera level is `LIMITED` and no camera lists a `RAW_SENSOR` size. | Yes |
| B: HAL image dump (`persist.vendor.hal.camera.debug.*`) | The HAL's own buffer dump in `/data/vendor/camera/`. | Yes | Not usable. Needs a patched library; even then the files have zero pixels (headers and library code only). | Unsafe (froze phone twice) |
| C: Direct V4L2 capture (`tools/bayer_cap`) | Bytes read straight from a `/dev/videoN` node. | Yes | Failed and unsafe. Nodes need HAL-owned inputs/controls; opening `/dev/video101`/`120` directly caused a camera firmware assert and watchdog reboot. | No |
| D: Read-only `LD_PRELOAD` hook in the running HAL (`tools/hook/`) | Copy of the Bayer frame the HAL already receives from the kernel. | Yes | **Works.** Real linear 4080x3060 10-bit Bayer (`pBAA` tag, actual phase GRBG); HAL stays alive and captures JPEG normally. | Yes |

Method D is the only method that gives real Bayer data on this phone. It does not
change any file on disk. The rest of this page keeps the history and the details
of all four methods.

## What "raw" means in each method

| Method | What you get | Root |
|---|---|---|
| A: Camera2 `RAW_SENSOR` | Sensor Bayer values in a DNG file. The values are not demosaiced. | No |
| B: HAL image dump | The HAL's own buffers as `.raw` files, including the Bayer node output. | Yes |
| C: Direct V4L2 capture | The bytes the sensor node hands to the kernel, with the sensor stride. | Yes |
| D: HAL hook | A copied frame from the HAL's `Image` after `DeviceNode::dequeueImage`. | Yes |

Method A is the safe one when the phone supports it. Method B is the closest to what
the HAL sees on paper, but it fails in practice. Method C gives the sensor format
untouched, but the camera stack may not start the sensor for you, and a direct open
can crash the camera firmware. Method D copies data from the running HAL and leaves
the HAL in control of every node.

## Path A: DNG from a camera app

Most Samsung phones list `RAW_SENSOR` in their Camera2 capabilities. A DNG holds the
Bayer plane and its colour filter pattern. It is raw data, not a JPEG.

1. Install OpenCamera (or any app that offers RAW/DNG).
2. Open Settings, Photo settings, and turn on **RAW** (some builds call it "Save RAW").
3. Take a photo. The DNG appears next to the JPEG in `DCIM/OpenCamera`.
4. Copy it out: `adb pull /sdcard/DCIM/OpenCamera/`.

Check the capability first:

```
adb shell dumpsys media.camera | grep -i -A2 "raw"
```

Look for `RAW_SENSOR` and for a raw size such as `4000x3000`. If the list is empty,
the app cannot get raw and you must use path B or C.

## Path B: the HAL's image dump

The camera HAL can write its own buffers to `/data/vendor/camera/`. The code is
`DebugDumpHelper` and `DebugDumpImageWriteHelper` in `camera.s5e8835.so`. The file name
comes from `DebugDumpNameHelper::getImageDumpName` (0x1c4330), the write from
`DebugDumpImageWriteHelper::writeImage` (0x1c5600).

The properties, as literal strings in the library:

| Property | Meaning |
|---|---|
| `persist.vendor.hal.camera.debug.enable` | Master debug switch. |
| `persist.vendor.hal.camera.debug.dump.image.mode` | `1` or `2` turns the image dump on. `0` turns it off. |
| `persist.vendor.hal.camera.debug.dump.image.startFrameNumber` | First frame to dump. |
| `persist.vendor.hal.camera.debug.dump.image.totalCount` | How many frames to dump. |
| `persist.vendor.hal.camera.debug.dump.image.sceneindex` | Scene (use case) filter. |
| `persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.preview` | Which video nodes to dump in preview. Comma-separated numbers. |
| `persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.reprocess` | The same for capture. |

Run these as root:

```
setprop persist.vendor.hal.camera.debug.enable 1
setprop persist.vendor.hal.camera.debug.dump.image.mode 1
setprop persist.vendor.hal.camera.debug.dump.image.totalCount 3
setprop persist.vendor.hal.camera.debug.dump.image.startFrameNumber 1
setprop persist.vendor.hal.camera.debug.dump.image.fimcVideoNum.preview 0
```

Then open the camera app and take a photo. Look for new files:

```
ls -l /data/vendor/camera/
```

The video number in the property list is the number of the `/dev/videoN` node, not its
name. Use path C's `list` command to learn which numbers are the Bayer nodes, then set
the property to those numbers. `0` means "no filter" only if you read the code that
way; test one number at a time.

**The gate that may stop this:** `DumpProperty::isEnable` (0x1c2f00) and
`DebugDumpHelper::isEnabled` (0x1c36c0) first call `ProductProperty::debugEnabled(true)`.
When that returns false, both return false before they read the dump property. The
cached flag comes from `ProductProperty::updateCaches` (0x1e9190), which reads build
properties. The names were not decoded. A retail build may keep the flag false, and then
no property unlocks the dump. Test it before you rely on it.

## Path C: direct capture from the Bayer node

`tools/bayer_cap.c` is a small V4L2 tool. It lists nodes and their formats, and captures
frames from one node. `tools/build.sh` builds it as a static aarch64 binary with the
Android NDK.

```
tools/build.sh
adb push tools/bayer_cap /data/local/tmp/
adb shell chmod 755 /data/local/tmp/bayer_cap
```

### 1. Get a root shell

Use your temporary root method. Keep the shell open. Then:

```
adb shell
su
```

### 2. List the nodes

```
/data/local/tmp/bayer_cap list
```

The output shows, for each node, the driver name, the card name and the sysfs name.
The Bayer outputs of this HAL come from fixed nodes; `DeviceNode::create` (0x1dce50)
builds the path as `/dev/video` + number. `CameraSensorNodeFactory::bayerVid`
(0x257020) and `bayerAebVid` (0x257160) give the numbers, but they read them from the
sensor configuration, so the numbers are not in the code. Find them by the sysfs name:
a node called `exynos-is-sensor` (or `...-sensor-0`) is the sensor node, and its format
list shows the Bayer tags.

### 3. Stop the camera provider

The HAL holds the nodes while it runs. Stop it first:

```
getprop | grep camera-provider
setprop ctl.stop vendor.camera-provider-2-7
```

Use the service name that `getprop` shows on your build. Confirm with
`getprop init.svc.vendor.camera-provider-2-7`; it must say `stopped`. You may also need
`setprop ctl.stop cameraserver`.

### 4. Capture

Take the fourcc and size from the `list` output. Example:

```
cd /data/local/tmp
./bayer_cap cap /dev/video12 4000x3000 pBAA /data/local/tmp/frame 3
```

If the single-plane call fails with `EINVAL`, the node is multi-plane:

```
./bayer_cap cap --mplane /dev/video12 4000x3000 pBAA /data/local/tmp/frame 3
```

Each frame is written as `frame_0000_4000x3000_pBAA.raw`, and the tool prints the
stride the driver accepted. The Bayer tags the HAL knows are on the
[Raw capture and Bayer](11-raw-and-bayer.md) page: `BA81`, `BG10`, `BG12`, `Y10 `,
`pBAA`, `pGAA`, `pRAA`, `pgAA`, `pBCC`, `pGCC`, `pRCC`, `pgCC`.

### 5. Start the camera again

```
setprop ctl.start vendor.camera-provider-2-7
```

### 6. Convert the frame on the PC

The `.raw` file is the buffer as the kernel gave it. It has the sensor stride, and the
lines may be padded. For a 10-bit `SGBRG10` node each pixel is one 16-bit word; for a
packed tag (`pBAA` and the other `p…`/`o…` tags) the bits are packed. A quick preview
with `python3` and `numpy`:

```
python3 - <<'EOF'
import numpy as np
w, h, stride = 4000, 3000, 8000   # stride from the tool output
d = np.fromfile("frame_0000_4000x3000_pBAA.raw", dtype="<u2")
d = d.reshape(h, stride // 2)[:, :w]
print(d.min(), d.max(), d.mean())
EOF
```

For a packed buffer, unpack the 10-bit groups first. For 8-bit `BA81`, use `uint8` and
no reshaping by 2.

## What happened on a real SM-A266B

Tested with a KernelSU root shell over adb (`su -c id` gives `uid=0`, context
`u:r:ksu:s0`).

**The nodes exist.** `bayer_cap list` found these camera nodes:

| Node | sysfs name |
|---|---|
| `/dev/video100` | `common` |
| `/dev/video101`, `102`, `104`, `105` | `exynos-is-ss0` to `ss4` |
| `/dev/video110` to `113` | `exynos-is-3indexs` |
| `/dev/video120` | `exynos-is-byrp` |
| `/dev/video130` | `exynos-is-rgbp` |
| `/dev/video140` | `exynos-is-mcfp` |
| `/dev/video150` | `exynos-is-yuvp` |
| `/dev/video160` | `exynos-is-mindexs` |
| `/dev/video170` | `exynos-is-lmeindex` |
| `/dev/video210` to `229` | `exynos-is-ssdevice_idvcvc` |
| `/dev/video240` to `242` | `exynos-is-pindexs` |

**Path C did not work.** On every `exynos-is` node:

- `VIDIOC_ENUM_FMT` returns `EINVAL` for both the single-plane and the multi-plane type.
- `VIDIOC_G_FMT` with the multi-plane type returns 0 but fills the struct with zeros.
- `VIDIOC_S_FMT` returns `EINVAL` for `pBAA`, `BA81` and `YUYV` at 4000x3000,
  1920x1080 and 640x480.
- `VIDIOC_REQBUFS` returns `EINVAL`.

The driver does not take a format until the HAL configures it. The HAL does that with
private controls (`V4L2_CID_IS_S_STREAM`, `V4L2_CID_IS_NOTIFY_HAL_INIT` and others)
on the `common` node. This tool does not send them, so the sensor never starts.

Correction (2026-12-16): these first tests sent `S_INPUT` index 0. The live trace
showed that each node needs its own input index (for example 257 for `/dev/video101`
and 17920 for `/dev/video120`). With the right index, `S_FMT` is accepted. See the
section at the end.

**Path A did not work.** The camera reports `INFO_SUPPORTED_HARDWARE_LEVEL` =
`LIMITED`, and no camera id (0 to 3) lists a `RAW_SENSOR` size. Samsung hides raw
capture from third-party apps on this build, so a DNG cannot be made through Camera2.
The app shows this on the home screen: `Camera2 level: LIMITED · no RAW_SENSOR`.

**Path B works after one patch.** With the stock library the properties do nothing:
`/data/vendor/camera/` stays empty. The gate is `ProductProperty::debugEnabled`
(0x1e9520), which returns false on a retail build. Patching that function to
`mov w0, #1; ret` and bind-mounting the patched library over
`/vendor/lib64/hw/camera.s5e8835.so` makes the dump work. The first frames appeared
at once, for example:

```
Scene000000_CAM0_F-1_D1_NonTnrFrm_W_0_Preview_P101_REAR0_SENSOR_Fmt-pBAA_Comp-0_PCnt-1_Meta-1_64_2032x1524_20261115_033559983.raw
```

That name gives the facts: node `P101` (`/dev/video101`, `exynos-is-ss0`), rear
sensor, format `pBAA` (packed 10-bit Bayer), 2032x1524, no compression. Each frame
has a `.rawmeta` file next to it. The dump writes as it goes, so a file can be
smaller than the final frame while the camera runs.

Every field of that name matches the library. The parts come from
`DebugDumpNameHelper::getDumpInfoStringMap` (0x1c4950), which holds `Scene%06d`,
`CAM%d`, `F%d`, `D%d`, `NonTnrFrm`, `P%d`, `Fmt-%s`, `Comp-%d`, `PCnt-%d` and the
`Meta-%d` and `_%dx%d_` parts. The path `/data/vendor/camera/` and the `.rawmeta`
extension are in `getImageDumpName` (0x1c4330). `pBAA` is one of the Bayer tags in
`ColorFormat::getBayerBufferSize` (0x1bfc60). That function also gives the stride:
the line length `(width * bits + 7) / 8`, rounded up to an alignment value.

Use `tools/enable-hal-dump.sh on` to do all of this, and `tools/enable-hal-dump.sh
off` to undo it. The patch itself is `tools/patch-hal-dump.py`. The mount and the
root shell are lost on reboot; the vendor file is not changed on disk.

**The app.** `bayerlab/` builds a debug APK (`app/build/outputs/apk/debug/app-debug.apk`).
It installs and runs on the phone. After the app was given root in the KernelSU
manager, the root features work: the app installs the tool, lists all nodes, stops the
camera provider (`camera provider 10072 stopped`) and runs a capture. The capture
still ends at `VIDIOC_S_FMT failed on this node` / `S_FMT with input 0: Invalid
argument`, for the reason above. The raw file viewer also works: a synthetic 640x480
`BG10` file opened from Download and decoded to a preview. The Camera2 RAW card is
hidden when no camera lists a `RAW_SENSOR` size, so the app does not offer that path
on this phone.

**The node is single-open.** While the camera app runs and the HAL holds the node,
opening it gives `Too many open files` (`EMFILE`). So the node cannot be read next to
the HAL either. The only way in is the HAL's own IS setup, or a copy of it.

**Pipeline nodes used by the HAL (verified by fd trace, 2026-12-15).** During a
camera preview (no shutter press), the camera provider process opened these
`/dev/video*` nodes: `101` (exynos-is-ss0, sensor), `110` (exynos-is-3indexs),
`120` (exynos-is-byrp), `130` (exynos-is-rgbp), `140` (exynos-is-mcfp),
`150` (exynos-is-yuvp), `160` (exynos-is-mindexs), `170` (exynos-is-lmeindex),
`240`, `12` (exynos-jpeg), and `50`. Many of these nodes were opened more than
once. This confirms that capture uses a multi-node Exynos IS pipeline, not one
V4L2 node. A custom capture program must configure this pipeline, not only read
one sensor node.

## Notes and limits

- The three paths are not the same data. Path B is the HAL's buffer after its own
  copy or crop. Path C is the node output. Path A is what the camera API exposes.
- With path C the sensor may stay off. The Exynos sensor node often needs its
  companion nodes to be streaming too, and it may need the sensor subdev to be powered.
  If `VIDIOC_DQBUF` times out, the sensor did not start. The HAL normally does this
  setup, and this tool does not repeat it.
- SELinux can block the open of `/dev/video*` or the property set. Run `setenforce 0`
  for the test. Do not leave it off.
- Temp root is lost on reboot. Every step must run again after a reboot.
- The raw sizes are large. A 4000x3000 10-bit frame is about 24 MB. Write to
  `/data/local/tmp` and pull the files before you take many frames.
- The paths and property names above come from the disassembly of
  `camera.s5e8835.so`. The dump gate in `ProductProperty::debugEnabled` was not decoded
  fully, so path B may not work on a retail build.

## HAL dump result (verified 2026-12-15)

The patch and dump enable work, but the dumped pixels are all zero. Modes 1, 2 and 3
were tested. Mode 3 is the capture path, and it also writes no Bayer values.

- Patch `0x1e9520` -> `mov w0,#1; ret` makes `ProductProperty::debugEnabled` return true.
- With `persist.vendor.hal.camera.debug.enable=1`, `dump.image.mode=1` (or 2), `totalCount=1`,
  `fimcVideoNum.preview=101`, the provider writes a correctly sized file:
  `Scene..._Fmt-pBAA_..._4080x3060_*.raw`, size 149,817,600 bytes.
- Every pixel byte is `0x00`. A 2032x1524 dump has 1,485 nonzero bytes out of 49,152 (metadata only). Modes 1 and 2 both give zero pixels.
- Changing the video node (`fimcVideoNum.preview`) to 120 (byrp) did not yield nonzero data.
- Mode 3 (capture path) was tested with a shutter press. It wrote only metadata-sized
  files (20,480 to 458,752 bytes), so no pixel data.
- The files are not plain pixel buffers. A 2032x1524 file of 331,776 bytes has a header
  at `0x8000` and an embedded `libbase.so` ELF at `0x38000` (`PT_LOAD` 2 at file
  `0x3f000`). The 765,952-byte file has a gralloc-core library at `0x69000` and a gralloc
  table at `0xa0000`. The nonzero bytes are headers and library code, not image pixels.
  This shows the dump is a debug memory dump of HAL/plugin state, not a frame buffer.
- Changing the video node (`fimcVideoNum.preview`) to 120 (byrp) did not yield nonzero data.
- The phone froze twice during dump tests (camera app freeze -> soft reboot). Restore normal
  state after every test: unmount, clear persist props, kill provider, delete dump files.
- Conclusion: the HAL dump path is not usable for real Bayer data on this build. The dump
  captures buffers before sensor data is written (or captures a placeholder). The real
  data is not reachable through this path.


## Headless HAL manager (app daemon)


The app starts a root shell script on launch. It runs as
`/data/local/tmp/bayerlab_daemon.sh` under `su`. It is not an Android app
process, so it does not show in recents or the active-apps list.


- While `/data/local/tmp/bayerlab_hold` exists: it kills the camera provider
  so the V4L2 nodes are free. The app creates this file only during a root
  direct-capture attempt.

- When the file is removed (or the app dies): it unmounts the patched vendor
  lib, clears the dump props, removes dump files and stops the kill loop. The
  provider starts again on its own.

- The daemon no longer stops the provider for the whole app session. The main
  camera screen uses a live preview through Camera2, so the provider must run.

## Ioctl trace results (verified 2026-12-15/16)

We ran a ptrace trace on the provider during a short preview (no shutter press).
The findings that matter for a direct capture program:

- The HAL uses the standard 64-bit `struct v4l2_format` layout. The union `fmt`
  starts at offset 8 because `v4l2_window` has a pointer (8-byte alignment).
  `S_FMT` request `0xc0d05605` has size `0xd0`. An earlier note that said the
  layout was non-standard was wrong.
- The HAL sets `type=10` (MPLANE), width, height, fourcc, field=0, colorspace=7
  (SRGB), `num_planes=1` and `plane_fmt[0].bytesperline`. It leaves sizeimage 0.
- `S_FMT` values seen: `/dev/video170` (lme) 1040x774 and 1664x1248 `GREY`;
  `/dev/video120` (byrp) 2032x1524 and 4080x3060 `pBAA` (bytesperline 2560 and
  5120); `/dev/video101` and `110` 32x64 `pBAA`; later `252`/`261`/`262`
  4080x3060 `pBAA` and `PM16` (bytesperline 6128).
- `S_INPUT` index values seen: 101->257, 110->35856, 120->17920, 130->5136,
  140->7696, 150->10256, 160->12816, 170->2560, 240->51264. Some nodes also
  accept a second input index with bit `0x1000000` set.
- `S_CTRL` 0x9a1054=1 and 0x9a1055=0 are sent on 120 and 170 before input/format.
  On 101, controls 0x9a103a=1, 0x9a1386=1, 0x9a129e=1 and 0x9a1045=133170676 are
  sent before `S_FMT`.
- `REQBUFS` uses count=64, type=10, memory=4 (DMABUF).
- `QBUF`/`DQBUF` use memory=4 (DMABUF). `DQBUF` returns -22 when no frame is
  ready.

## Direct capture test after the trace (verified 2026-12-16)

`tools/bayer_cap` now takes `--input N`, `--bpl N`, `--dmabuf`, `--bufsize N`,
`--bufs N` and `--ctrl ID:VAL`.

Tested with the provider stopped:

- `/dev/video101`, `--input 257`: `S_INPUT` ok, `S_FMT` 32x64 `pBAA` accepted.
  `G_FMT` returns zeros. `REQBUFS` with MMAP and with DMABUF (8 or 64 buffers,
  count 64) still returns `EINVAL`.
- `/dev/video120`, `--input 17920`: the two controls succeed, but `S_INPUT`
  returns `Too many open files` (`EMFILE`). `S_FMT` then returns `EINVAL`.
- The same `EMFILE` on input happens when the provider is not in its normal
  pipeline state. The HAL sets up all pipeline nodes together before it
  streams, so one node alone does not reach the streaming state.
- After each test: provider restarted, dump props 0, no mount.

Next: find which control or companion-node state makes `REQBUFS` accept DMABUF
on `/dev/video101` and removes the `EMFILE` on `/dev/video120`.

## App UI (rewritten 2026-12-16)

The app opens on a camera screen: full-screen Camera2 preview, PHOTO mode,
shutter, thumbnail and camera switch. Photos are saved as JPEG to
`Pictures/BayerLab`. RAW mode shows a warning: direct capture is disabled
because it crashed the camera firmware. The app code is split into small files:

| File | Content |
|---|---|
| `MainActivity.kt` | Activity, theme, screen navigation |
| `CameraController.kt` | Camera2 preview and JPEG capture |
| `CameraScreen.kt` | Camera UI |
| `SettingsScreen.kt` | Settings |
| `DiagnosticsScreen.kt` | Diagnostics hub, V4L2 node list, raw file viewer, Camera2 RAW |
| `RawCamera.kt` | Camera2 raw (DNG) capture |
| `BayerRaw.kt` | Raw Bayer decode and PGM export |
| `BayerHook.kt` | App-driven hook capture: starts hooked provider, takes one frame, restores stock state |
| `Shell.kt` | Root shell helpers |

The old HAL dump screens, the provider-kill daemon and the direct capture code
path were removed. The node list uses `tools/bayer_cap.c`, built into app assets
by `tools/build.sh`.

One UI look: black background, white shutter ring, blue accent, dark rounded
settings cards.

Root is provided by the on-device KernelSU fork (BakaSU). The app tries these su
paths in order: `/system/bin/su`, `/data/adb/ksu/bin/su`,
`/data/adb/bakasu/bin/su`, then the usual fallbacks.

## Crash after direct capture test (verified 2026-12-16)

The phone rebooted during direct V4L2 tests on 2026-12-16. Logs pulled over USB:

- `/data/log/power_off_reset_reason.txt`: reset at 17:31:04, type `DP`,
  `RST_STAT: SOFT`, `WDGC: is_debug_s2d+0x19c/0x238 [pablo_libs]`.
- Kernel log tail (`dumpstate_lastkmsg_20261216_173104_18_DP.log.gz`):
  at uptime 60621.8 s the wide camera `S5KJN1_P` was opened (stream
  `WNC-EarlySensor`, LME/BYRP/RGBP/MCFP/YUVP, 2032x1524@120 10-bit `pBAA`).
  At 60622.087 s: `PABLO_IHC_ERROR: 0x818, 0x8f9a8`, then
  `is_debug_s2d:1370:[DBG] S2D!!!: DDK/RTA ASSERT`, then
  `debug-snapshot dss: Caller: is_debug_s2d+0x19c/0x238 [pablo_libs] msg:none, WDTRESET right now!`
  and `reboot reason: 0x1000100 - Little Watchdog Reset`.
- So the camera ICPU firmware hit an assert while the BYRP node was opened
  directly. The kernel did an S2D (shutdown-to-dump) watchdog reset. This is a
  kernel/camera-firmware crash, not an Android app crash.

Result: direct V4L2 open of the sensor node is not safe on this device. The
app's RAW mode and the daemon's provider kill were disabled. Do not open
`/dev/video101` or `/dev/video120` directly again without a safe start/stop
sequence. The 17:35 reboot (`reason: reboot,shell`) was a normal shell reboot,
not a crash.

Note: the app was not installed after the reboot (`pm list packages` had no
`com.athena.bayerlab`).

## Method D: read-only hook inside the running HAL (verified 2026-12-16)

This is the working method. A small hook loads into the camera provider process.
The HAL keeps running as normal. The hook copies the Bayer buffer that the HAL
already gets from the kernel. It does not open any V4L2 node and does not change
any file on disk.

`tools/hook/bayer_hook.c` is an `LD_PRELOAD` library. It wraps two exported
functions of `camera.s5e8835.so`:

| Function | Address | Why the hook needs it |
|---|---|---|
| `DeviceNode::dequeueImage(Image*&, unsigned int*)` | `0x1df9d0` | Receives every frame buffer from a V4L2 node. It fills an `Image`. |
| `VendorCameraProperty::getPixelCompressionInfo(int) const` | `0x4b3f10` | Called from `VendorCameraScenario::prepareSensorStreamConfig` (call site `0x43b958`). Sets `SENSOR_BAYER_COMPRESSION`. |

How the hook works:

1. In `hook_dequeue`, call the real `dequeueImage` and keep its result.
2. Read the returned `Image` with the HAL's own exported functions. Offsets in
   `camera.s5e8835.so`: `Image::pixelFormat` `0x1cc2b0`, `imageWidth` `0x1cc280`,
   `imageHeight` `0x1cc290`, `buffer` `0x1cc1f0`, `Image::sync` `0x1cd400`,
   `Image::writeToFile` `0x1ccfd0`, `Buffer::size` `0x1bbbf0`. Other offsets used:
   `Image::buffers` `0x1cc200`, `Image::bufferStride` `0x1cc690`, compression
   getter `0x1cc2f0`, `Buffer::address` `0x1bbc10`, `Buffer::fd` `0x1bbc00`.
3. If the format is a Bayer tag, the image is at least 1000x1000, and the buffer
   is at least 1 MB, call `Image::sync` (it syncs the DMA buffer) and then
   `Image::writeToFile`. The first four real frames go to `BAYER_HOOK_DIR` as
   `frame_<n>_<w>x<h>_c<n>_<fourcc>.raw`. Small frames (for example 4096 bytes)
   are placeholders and are skipped.
4. Return the original result of `dequeueImage` unchanged.
5. `hook_compinfo` always returns `0`. With stock settings, the BYRP Bayer stream
   (4080x3060 `pBAA`, stride 5120) is SBWC compressed: the frame was 15,765,504
   bytes arranged in 256x1 pixel blocks inside 320-byte slots. A compressed frame
   is not a linear Bayer image. Returning `0` makes the HAL set
   `SENSOR_BAYER_COMPRESSION` to 0, so the frame is linear: 4080x3060 packed 10-bit,
   5100 data bytes per row, 5120-byte stride, 15,667,200 bytes per frame. This
   override exists only in the provider process memory.

Two details that the hook must handle:

- **No `dlsym` for HAL symbols.** The HAL library is loaded in a local linker
  scope, so `dlsym` returns null. The hook reads `/proc/self/maps`, finds the
  mapping of `camera.s5e8835.so` with file offset 0, and adds the fixed offsets
  above. This matches SM-A266B build `camera.s5e8835.so` only.
- **Linker namespace.** The vendor executable cannot load an `LD_PRELOAD` file
  from `/data/local/tmp` (the linker rejects it). The hook file is bind-mounted
  over an unused vendor library path,
  `/vendor/lib64/hw/android.hardware.renderscript@1.0-impl.so`, so the loader can
  read it from the vendor namespace. The mount is removed after the test.

### Run the hook

Preconditions: KernelSU root works (`su -c id` gives `uid=0`), the app APK is
installed, and the screen is unlocked. Stop the app first.

```
# 1. Build and push the hook (on the PC).
sh tools/hook/build.sh
adb push tools/hook/bayer_hook.so /data/local/tmp/bayer_hook.so

# 2. Make an output directory the HAL can write to.
adb shell 'mkdir -p /data/local/tmp/bayer_hook; chmod 777 /data/local/tmp/bayer_hook'
adb shell 'rm -f /data/local/tmp/bayer_hook/*'
adb shell 'am force-stop com.athena.bayerlab'

# 3. Stop the stock provider, bind-mount the hook, start the hook provider.
#    Keep LD_PRELOAD only in the env of the provider, not in the shell.
adb shell "su -c 'setprop ctl.stop sec-camera-provider'"
adb shell "su -c 'mount --bind /data/local/tmp/bayer_hook.so /vendor/lib64/hw/android.hardware.renderscript@1.0-impl.so'"
adb shell "su -c 'setsid /system/bin/env LD_PRELOAD=/vendor/lib64/hw/android.hardware.renderscript@1.0-impl.so BAYER_HOOK_DIR=/data/local/tmp/bayer_hook /vendor/bin/hw/vendor.samsung.hardware.camera.provider-service_64 </dev/null >/data/local/tmp/bayer_hook/provider.out 2>&1 &'"

# 4. Open the camera app (the preview starts the sensor stream).
adb shell 'am start -n com.athena.bayerlab/.MainActivity'
```

Wait about 5 seconds. Then check the log and files:

```
adb shell 'cat /data/local/tmp/bayer_hook/hook.log; ls -l /data/local/tmp/bayer_hook/; pidof vendor.samsung.hardware.camera.provider-service_64'
```

A good log shows `resolve: base=... dequeue=...`, `compinfo: forced compression 0`,
lines like `bayer: fmt=41414270 w=4080 h=3060 nb=1 b0size=15765504 ... bpl=5120 comp=0`,
and `dump: .../frame_0_4080x3060_c0_41414270.raw -> 1`.

Pull one frame and decode it on the PC:

```
adb pull /data/local/tmp/bayer_hook/frame_0_4080x3060_c0_41414270.raw captures/bayer_4080x3060_10bit_pBAA_BGGR.raw
cd captures && python3 run.py
```

### Restore normal state (always do this)

```
adb shell 'am force-stop com.athena.bayerlab'
pid=$(adb shell pidof vendor.samsung.hardware.camera.provider-service_64 | tr -d '\r')
adb shell "su -c 'kill $pid'"
adb shell "su -c 'umount /vendor/lib64/hw/android.hardware.renderscript@1.0-impl.so'"
adb shell "su -c 'setprop ctl.start sec-camera-provider'"
adb shell 'getprop init.svc.sec-camera-provider; mount | grep -c renderscript'
adb shell 'rm -rf /data/local/tmp/bayer_hook /data/local/tmp/bayer_hook.so'
```

Expected: `running`, `0` mounts of `renderscript`, provider process owned by
`cameraserver`. Start the app and check that the preview is live.

Notes for running it safely:

- Compute the hook PID on the PC (`pidof` above). Do not use `pkill -f` with a
  pattern that matches your own shell.
- Do not export `LD_PRELOAD` before `setsid` or `toybox`. Use `/system/bin/env`
  only on the provider command as shown.
- Start the provider detached (`setsid ... </dev/null >... 2>&1 &`). A foreground
  provider started from `adb shell` can get `SIGPIPE` when the shell exits.
- If you forget the restore step, the phone still works, but after a reboot the
  init service starts the stock provider normally. Always unmount and remove the
  temporary files.

### Frame format (`pBAA`, 4080x3060)

The linear frame is now understood and matches `captures/run.py`:

| Item | Value |
|---|---|
| Size | 4080 x 3060 pixels |
| FourCC | `pBAA` tag (named `SBGGR10P`, packed 10-bit Bayer) |
| Colour filter | **GRBG**, not BGGR (see below) |
| Row stride | 5120 bytes (5100 data bytes + 20 padding) |
| File size | 15,667,200 bytes = 3060 x 5120 |
| Bit packing | continuous LSB-first bit stream per row: pixel `i` = bits `[10*i, 10*i+10)` of the row. **Not** 5-byte MIPI groups. |
| Black level | about 64; sample min 30, max 979, mean 187.7 |

**Why GRBG despite the `pBAA` tag:** the tag names MIPI `SBGGR10P` (BGGR),
but the BYRP stream starts one row lower. That 1-row vertical offset changes
the 2x2 pattern from BGGR to GRBG. Decode with GRBG. In OpenCV the name is
inverted: `cv2.COLOR_BayerGB2BGR` is the GRBG demosaic. Demosaicing GRBG as
BGGR splits green into equal fake red and fake blue, so red and blue cancel
out and the image looks grey/sepia. That was the real cause of the earlier
grey preview, not grey-world white balance.

Check for a right unpack: neighbouring pixels correlate strongly (autocorrelation
about 0.4 at 1 pixel and 0.98 at 2 pixels in the sample frame). A wrong 5-byte
group unpack gives weak correlation and a gray noisy image. Check for the right
phase: in the sample frame even columns on even rows are brighter (green).

### Test results (verified on SM-A266B)

- Hook loaded; `resolve` printed the base address and `dequeueImage`.
- Real frames seen: `pBAA` 4080x3060, stride 5120. 2032x1524 frames appeared only
  as 4096-byte placeholders during preview. The real buffer before the override
  was 15,765,504 bytes (SBWC compressed); with compression off it is 15,667,200
  bytes linear.
- Decoded frame shows the real scene with true colours: a white desk, blue
  striped cloth on the left, a dark object on the right, and a red/pink/green
  floral wall behind. The earlier grey/sepia look came from decoding the GRBG
  buffer as BGGR, not from grey-world white balance.
- HAL stability: the provider PID stayed alive for the whole test. Preview kept
  running, and a JPEG saved with the volume key worked.
- Restore was checked after each test: `init.svc.sec-camera-provider=running`,
  process owner `cameraserver`, zero `renderscript` mounts, app preview works.
- A sample raw frame, preview image, decoder `run.py`, and format notes are in
  `captures/` (see `captures/README.md`).

### Limits of Method D

- The Diagnostics screen has a **Capture Bayer frame** button. It copies the
  hook from app assets, stops the provider, bind-mounts the hook, starts the
  hooked provider, opens a short camera stream, copies and decodes one frame,
  saves the raw frame as `Pictures/BayerLab/BAYER_*.dng` (uncompressed 16-bit
  DNG, GRBG CFA, black level 64, white level 1023) for the gallery, and always
  restores the stock provider and removes the mount. The manual commands above
  stay useful for tests. The app flow needs root and camera permission.
- Compression is turned off only inside the hooked provider. The normal stock
  provider keeps SBWC compression on. Decoding a stock compressed frame would
  need the SBWC path (`libsbwchelper.so` / `SbwcDecompService`), which was not
  finished.
- The function offsets are tied to this `camera.s5e8835.so` build. A firmware
  update can change them.
- Only the first 4 real frames are saved per run; change the limit in
  `hook_dequeue` if more are needed. Each frame is about 15 MB.
