# libexynosv4l2.so — complete function catalogue

40 functions, sorted by address. Columns: address, size in bytes, category, demangled name, and what the body calls or references.

Back to [library page](../libs/05-libexynosv4l2.md).

## Index of modules

| Module | Functions |
|---|---|
| `exynos_v4l2` | 27 |
| `exynos_subdev` | 13 |

## exynos_v4l2

| Address | Bytes | Category | Function | What it does |
|---|---|---|---|---|
| `0x3000` | 48 | veneer | `exynos_v4l2_open` | Short trampoline: continues in __cxa_finalize, exynos_v4l2_open. |
| `0x3030` | 192 | logic | `exynos_v4l2_open` | Calls open, __stack_chk_fail; 1 local call(s); frame 256 B. |
| `0x30f0` | 896 | logic+log | `exynos_v4l2_open_devname` | Calls __errno, strerror, __android_log_print, lstat, fopen, fgets; 1 local call(s); refs "/dev/video%d", "libexynosv4l2", "try node: %s"; frame 496 B. |
| `0x3470` | 80 | logic+log | `exynos_v4l2_close` | Calls close, __android_log_print; refs "libexynosv4l2", "%s: invalid fd: %d", "exynos_v4l2_close". |
| `0x34c0` | 288 | v4l2-ioctl | `exynos_v4l2_enuminput` | Calls ioctl, __android_log_print, __strncpy_chk2, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "%s: no matching index founds", "exynos_v4l2_enuminput"; frame 144 B. |
| `0x35e0` | 224 | v4l2-ioctl | `exynos_v4l2_s_input` | Calls ioctl, __errno, strerror, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_S_INPUT (%d - %s)", "%s: invalid fd: %d"; frame 144 B. |
| `0x36c0` | 288 | v4l2-ioctl | `exynos_v4l2_querycap` | Calls ioctl, __errno, strerror, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_QUERYCAP (%d - %s)", "%s: invalid fd: %d"; frame 144 B. |
| `0x37e0` | 240 | v4l2-ioctl | `exynos_v4l2_enum_fmt` | Calls ioctl, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "%s: unsupported pixel format", "exynos_v4l2_enum_fmt"; frame 128 B. |
| `0x38d0` | 256 | v4l2-ioctl | `exynos_v4l2_g_fmt` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_G_FMT (%d - %s)", "%s: invalid fd: %d". |
| `0x39d0` | 304 | v4l2-ioctl | `exynos_v4l2_try_fmt` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_TRY_FMT (%d - %s)", "%s: invalid fd: %d". |
| `0x3b00` | 16 | veneer | `exynos_v4l2_s_fmt` | Short trampoline: continues in exynos_v4l2_try_fmt. |
| `0x3b10` | 368 | v4l2-ioctl | `exynos_v4l2_reqbufs` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_REQBUFS (%d - %s)", "%s: invalid fd: %d". |
| `0x3c80` | 304 | v4l2-ioctl | `exynos_v4l2_querybuf` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_QUERYBUF (%d - %s)", "%s: invalid fd: %d". |
| `0x3db0` | 304 | v4l2-ioctl | `exynos_v4l2_qbuf` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_QBUF (%d - %s)", "%s: invalid fd: %d". |
| `0x3ee0` | 320 | v4l2-ioctl | `exynos_v4l2_dqbuf` | Calls ioctl, __errno, __android_log_print, strerror; 1 local call(s); refs "libexynosv4l2", "%s: invalid fd: %d", "exynos_v4l2_dqbuf". |
| `0x4020` | 288 | v4l2-ioctl | `exynos_v4l2_streamon` | Calls ioctl, __errno, strerror, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_STREAMON (%d - %s)", "%s: invalid fd: %d"; frame 64 B. |
| `0x4140` | 288 | v4l2-ioctl | `exynos_v4l2_streamoff` | Calls ioctl, __errno, strerror, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_STREAMOFF (%d - %s)", "%s: invalid fd: %d"; frame 64 B. |
| `0x4260` | 256 | v4l2-ioctl | `exynos_v4l2_cropcap` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_CROPCAP (%d - %s)", "%s: invalid fd: %d". |
| `0x4360` | 256 | v4l2-ioctl | `exynos_v4l2_g_crop` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_G_CROP (%d - %s)", "%s: invalid fd: %d". |
| `0x4460` | 256 | v4l2-ioctl | `exynos_v4l2_s_crop` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_S_CROP (%d - %s)", "%s: invalid fd: %d". |
| `0x4560` | 224 | v4l2-ioctl | `exynos_v4l2_g_ctrl` | Calls ioctl, __errno, strerror, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_G_CTRL (%d - %s)", "%s: invalid fd: %d"; frame 64 B. |
| `0x4640` | 192 | v4l2-ioctl | `exynos_v4l2_s_ctrl` | Calls ioctl, __errno, __android_log_print, __stack_chk_fail; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_S_CTRL (%d)", "%s: invalid fd: %d"; frame 48 B. |
| `0x4700` | 144 | v4l2-ioctl | `exynos_v4l2_prepare` | Calls ioctl, __errno, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_PREPARE_BUF (%d)", "%s: invalid fd: %d". |
| `0x4790` | 240 | v4l2-ioctl | `exynos_v4l2_g_parm` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_G_PARM (%d - %s)", "%s: invalid fd: %d". |
| `0x4880` | 240 | v4l2-ioctl | `exynos_v4l2_s_parm` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_S_PARM (%d - %s)", "%s: invalid fd: %d". |
| `0x4970` | 192 | v4l2-ioctl | `exynos_v4l2_g_ext_ctrl` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_G_EXT_CTRLS (%d - %s)", "%s: invalid fd: %d". |
| `0x4a30` | 192 | v4l2-ioctl | `exynos_v4l2_s_ext_ctrl` | Calls ioctl, __errno, strerror, __android_log_print; 1 local call(s); refs "libexynosv4l2", "failed to ioctl: VIDIOC_S_EXT_CTRLS (%d - %s)", "%s: invalid fd: %d". |

## exynos_subdev

| Address | Bytes | Category | Function | What it does |
|---|---|---|---|---|
| `0x4af0` | 192 | logic | `exynos_subdev_open` | Calls open, __stack_chk_fail; 1 local call(s); frame 256 B. |
| `0x4bb0` | 560 | logic+log | `exynos_subdev_get_node_num` | Calls lstat, __android_log_print, fopen, fgets, fclose, strlen; 2 local call(s); refs "/dev/v4l-subdev%d", "libexynosv4l2-subdev", "try node: %s"; frame 464 B. |
| `0x4de0` | 720 | logic+log | `exynos_subdev_open_devname` | Calls lstat, __android_log_print, fopen, fgets, fclose, strlen; 2 local call(s); refs "/dev/v4l-subdev%d", "libexynosv4l2-subdev", "try node: %s"; frame 496 B. |
| `0x50b0` | 80 | logic+log | `exynos_subdev_close` | Calls close, __android_log_print; refs "libexynosv4l2-subdev", "%s: invalid fd: %d", "exynos_subdev_close". |
| `0x5100` | 176 | v4l2-ioctl | `exynos_subdev_enum_frame_size` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_ENUM_FRAME_SIZE", "%s: invalid fd: %d". |
| `0x51b0` | 176 | v4l2-ioctl | `exynos_subdev_g_fmt` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_G_FMT", "%s: invalid fd: %d". |
| `0x5260` | 176 | v4l2-ioctl | `exynos_subdev_s_fmt` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_S_FMT", "%s: invalid fd: %d". |
| `0x5310` | 176 | v4l2-ioctl | `exynos_subdev_g_crop` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_G_CROP", "%s: invalid fd: %d". |
| `0x53c0` | 176 | v4l2-ioctl | `exynos_subdev_s_crop` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_S_CROP", "%s: invalid fd: %d". |
| `0x5470` | 176 | v4l2-ioctl | `exynos_subdev_enum_frame_interval` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_ENUM_FRAME_INTE", "%s: invalid fd: %d". |
| `0x5520` | 176 | v4l2-ioctl | `exynos_subdev_g_frame_interval` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_G_FRAME_INTERVA", "%s: invalid fd: %d". |
| `0x55d0` | 176 | v4l2-ioctl | `exynos_subdev_s_frame_interval` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_S_FRAME_INTERVA", "%s: invalid fd: %d". |
| `0x5680` | 168 | v4l2-ioctl | `exynos_subdev_enum_mbus_code` | Calls ioctl, __android_log_print; 1 local call(s); refs "libexynosv4l2-subdev", "failed to ioctl: VIDIOC_SUBDEV_ENUM_MBUS_CODE", "%s: invalid fd: %d". |
