# libexynosv4l2.so

V4L2 and subdev ioctl wrappers. 39 exported C functions, no state.

## File facts

| Item | Value |
|---|---|
| Stage | Kernel interface helper (called by the SoC HAL) |
| File size | 26.5 KB |
| Code (`.text`) | 9.8 KB |
| Functions found | 40 |
| Exported functions (`dynsym`) | 39 |
| Imported symbols | 16 |
| Build ID | `f4164a8641f01744f3bd2e66beedb6e0` |
| Android API | 33 |
| SONAME | `libexynosv4l2.so` |

Dependencies (`DT_NEEDED`): `liblog.so`, `libutils.so`, `libexynosutils.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

A small C library with one function per V4L2 operation. Each function takes a
file descriptor, sets up the request struct on the stack (zeroed with `movi
v0.2d, #0`), calls `ioctl()`, and returns 1 on success and 0 or -1 on failure —
the exact convention differs per function and is listed below.

Two families exist:

- `exynos_v4l2_*` — video node operations on `/dev/videoN`.
- `exynos_subdev_*` — sub-device operations (sensor, CSIS, ISP) on
  `/dev/v4l-subdevN`.

## Device discovery

`exynos_v4l2_open_devname` (0x30f0, 896 bytes) is the interesting function. It
loops up to 256 times, formats `/dev/video%d`, calls `lstat`, skips anything that
is not a character device, reads
`/sys/class/video4linux/video%d/name` with `fopen`/`fgets` (64-byte buffer), and
compares the first `strlen(name)` bytes with the requested name using `strncmp`.
On a match it logs the found index and calls `open`. Errors use
`__errno`/`strerror` and tag `ExynosCamera` at priority 6 (error). The check
`cmp x27, x8, lsl #8` with `x27 = 0x5100` compares the V4L2 `vfl_type` byte
(`'Q' << 8`, the "video" node type).

`exynos_subdev_get_node_num` (0x4bb0) scans 64 subdev nodes, formats
`/dev/v4l-subdev%d`, and compares the requested sensor name with
`/sys/class/video4linux/v4l-subdev%d/name`. Its log tag is
`libexynosv4l2-subdev`. `exynos_subdev_open_devname` (0x4de0) repeats the scan and
opens the node it finds.

## ioctl codes found in the code

Each wrapper is confirmed by the constant it loads into `w1`:

| Function | Code | ioctl name |
|---|---|---|
| `exynos_v4l2_querycap` | `0x80685600` | `VIDIOC_QUERYCAP` |
| `exynos_v4l2_enuminput` | `0xc050561a` | `VIDIOC_ENUMINPUT` |
| `exynos_v4l2_s_input` | `0xc0045627` | `VIDIOC_S_INPUT` |
| `exynos_v4l2_enum_fmt` | `0xc0405602` | `VIDIOC_ENUM_FMT` |
| `exynos_v4l2_g_fmt` | `0xc0d05604` | `VIDIOC_G_FMT` |
| `exynos_v4l2_s_fmt` | `0xc0d05605` | `VIDIOC_S_FMT` (16-byte entry: loads the code, then continues inside `exynos_v4l2_try_fmt`) |
| `exynos_v4l2_try_fmt` | `0xc0d05640` | `VIDIOC_TRY_FMT` |
| `exynos_v4l2_reqbufs` | `0xc0145608` | `VIDIOC_REQBUFS` |
| `exynos_v4l2_querybuf` | `0xc0585609` | `VIDIOC_QUERYBUF` |
| `exynos_v4l2_qbuf` | `0xc058560f` | `VIDIOC_QBUF` |
| `exynos_v4l2_dqbuf` | `0xc0585611` | `VIDIOC_DQBUF` |
| `exynos_v4l2_streamon` | `0x40045612` | `VIDIOC_STREAMON` |
| `exynos_v4l2_streamoff` | `0x40045613` | `VIDIOC_STREAMOFF` |
| `exynos_v4l2_cropcap` | `0xc02c563a` | `VIDIOC_CROPCAP` |
| `exynos_v4l2_g_crop` | `0xc014563b` | `VIDIOC_G_CROP` |
| `exynos_v4l2_s_crop` | `0x4014563c` | `VIDIOC_S_CROP` |
| `exynos_v4l2_g_ctrl` | `0xc008561b` | `VIDIOC_G_CTRL` |
| `exynos_v4l2_s_ctrl` | `0xc008561c` | `VIDIOC_S_CTRL` |
| `exynos_v4l2_prepare` | `0xc058565d` | `VIDIOC_PREPARE_BUF` |
| `exynos_v4l2_g_parm` | `0xc0cc5615` | `VIDIOC_G_PARM` |
| `exynos_v4l2_s_parm` | `0xc0cc5616` | `VIDIOC_S_PARM` |
| `exynos_v4l2_g_ext_ctrl` | `0xc0205647` | `VIDIOC_G_EXT_CTRLS` |
| `exynos_v4l2_s_ext_ctrl` | `0xc0205648` | `VIDIOC_S_EXT_CTRLS` |
| `exynos_subdev_enum_mbus_code` | `0xc0305602` | `VIDIOC_SUBDEV_ENUM_MBUS_CODE` |
| `exynos_subdev_g_fmt` | `0xc0585604` | `VIDIOC_SUBDEV_G_FMT` |
| `exynos_subdev_s_fmt` | `0xc0585605` | `VIDIOC_SUBDEV_S_FMT` |
| `exynos_subdev_enum_frame_size` | `0xc040564a` | `VIDIOC_SUBDEV_ENUM_FRAME_SIZE` |
| `exynos_subdev_g_frame_interval` | `0xc0305615` | `VIDIOC_SUBDEV_G_FRAME_INTERVAL` |
| `exynos_subdev_s_frame_interval` | `0xc0305616` | `VIDIOC_SUBDEV_S_FRAME_INTERVAL` |
| `exynos_subdev_enum_frame_interval` | `0xc040564b` | `VIDIOC_SUBDEV_ENUM_FRAME_INTERVAL` |
| `exynos_subdev_g_crop` | `0xc038563b` | `VIDIOC_SUBDEV_G_CROP` |
| `exynos_subdev_s_crop` | `0xc038563c` | `VIDIOC_SUBDEV_S_CROP` |

## Validation rules visible in the code

`exynos_v4l2_g_fmt` and `exynos_v4l2_try_fmt` reject a `type` above 0x7f unless
it is one of the types in the bit mask `0x60e` (the multi-planar and
single-planar capture/output types). `exynos_v4l2_querycap` compares the driver's
capabilities with the requested set. `exynos_v4l2_close` returns -1 and logs for a
negative descriptor, otherwise calls `close`.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x30f0` | 896 | `exynos_v4l2_open_devname` | Open a video node by name: scans /dev/video0..255, reads sysfs name, compares, opens. |
| `0x4de0` | 720 | `exynos_subdev_open_devname` | Open a subdev by name, with the same sysfs scan. |
| `0x4bb0` | 560 | `exynos_subdev_get_node_num` | Count or find the subdev node number for a sensor name. |
| `0x38d0` | 256 | `exynos_v4l2_g_fmt` | VIDIOC_G_FMT with a format-type whitelist. |
| `0x3ee0` | 320 | `exynos_v4l2_dqbuf` | VIDIOC_DQBUF: the dequeue call used by the stream loop. |
| `0x4700` | 144 | `exynos_v4l2_prepare` | VIDIOC_PREPARE_BUF for buffer pre-queueing. |
| `0x3470` | 80 | `exynos_v4l2_close` | Close a video node; rejects negative descriptors. |

## Code layout by module

2 modules visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `exynos_v4l2` | 27 | 6896 |
| `exynos_subdev` | 13 | 3128 |

Function categories: v4l2-ioctl 31, logic+log 5, veneer 2, logic 2.

## Full function list

All 40 functions, with address, size, category and the resolved description: [../catalogue/libexynosv4l2.md](../catalogue/libexynosv4l2.md). The raw machine listing is [../../analysis/disasm/libexynosv4l2.s](../../analysis/disasm/libexynosv4l2.s).

## Analysis notes and limits

- All functions are leaf wrappers except `open_devname` and `get_node_num`. Their
  `ioctl` codes are read from the instruction stream, so the mapping is exact.
- No source-level error codes: functions return 1/0/-1 and only log through
  `__android_log_print`.
