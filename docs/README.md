# Samsung camera HAL — disassembly and function documentation

All seven shared objects in `a26_cam_hal/` are disassembled and every function is listed with what it does.

- 7227 functions documented across 7 libraries
- 3.5 MB of AArch64 machine code in total
- Hand-written architecture notes for every library

## Documents

| Document | Content |
|---|---|
| [System map](00-system-map.md) | How the libraries connect and how a capture request moves |
| [camera.s5e8835.so](libs/01-camera.s5e8835.md) | SoC camera3 HAL module for Exynos s5e8835: pipeline, scenarios, processors, sensors. |
| [libsamsungcamerahwl_impl.so](libs/02-libsamsungcamerahwl_impl.md) | HAL vendor layer: implements the `*Hwl` interfaces over `camera_module_t` and `camera3_device_t`. |
| [libsamsungcamerahal.so](libs/03-libsamsungcamerahal.md) | AIDL provider, device and session objects. Thin forwarders to the HWL interfaces. |
| [libsamsungcamerahalutils.so](libs/04-libsamsungcamerahalutils.md) | Metadata and vendor-tag utilities: `HalCameraMetadata` and `VendorTagManager`. |
| [libexynosv4l2.so](libs/05-libexynosv4l2.md) | V4L2 and subdev ioctl wrappers. 39 exported C functions, no state. |
| [libexynos_sensor_interface.so](libs/06-libexynos_sensor_interface.md) | Sensor interface helper: lock-free ring buffer, mmap device, sysfs nodes, sensor manager. |
| [camera.unihal.default.so](libs/07-camera.unihal.default.md) | Placeholder module. Contains no camera code. |
| [Raw capture and Bayer](11-raw-and-bayer.md) | Every Bayer and raw path: formats, remosaic, binning, pure raw, crop, PAF; BYRP format note (contiguous 10-bit LE, GRBG phase) |
| [Getting raw on the phone](12-get-raw-on-device.md) | Four methods to get Bayer files from the device: DNG, HAL dump, direct V4L2 capture, read-only HAL hook (the working one); linear BYRP frame format (5120 stride, contiguous 10-bit LE, GRBG) |
| [Function catalogues](catalogue/) | One table per library with every function |

## Method

1. `aarch64-linux-gnu-objdump -d --no-show-raw-insn` on each `.so`. The full AArch64 listing of each library is generated into `analysis/disasm/<lib>.s`.
2. `analysis/analyze.py` splits the listing into functions, computes size and stack frame, resolves the `bl` targets to library imports (PLT) and internal callees, and reconstructs every string literal address from `adrp`+`add` pairs. Output: `analysis/functions/<lib>.json` and `.tsv`.
3. `analysis/pltmap.py` builds an exact PLT map. objdump cannot name every PLT entry in these builds (the stub layout varies), so the script joins the `R_AARCH64_JUMP_SLOT` relocations to the `adrp`/`add` pair of each stub. Every documented `bl` target is resolved this way.
4. `analysis/gen_docs.py` turns that data into the pages in this folder.

The generated `analysis/disasm`, `analysis/functions` and build folders are not
kept in the project. Run the scripts in `analysis/` to rebuild them from the
libraries in `a26_cam_hal/`.

## How to read the catalogue columns

| Category | Meaning |
|---|---|
| `logic` | Mixed code: virtual calls, jobs, state changes |
| `logic+log` | The same, and it logs on success or error |
| `log-only` | Every call it makes is a log or trace call (thin forwarder) |
| `metadata` | Works on `camera_metadata_t` (Android camera metadata) |
| `v4l2-ioctl` | One `ioctl()` on a video node, with the request code |
| `constructor` / `destructor` | C++ object setup / teardown |
| `thunk` | Empty stub of 8 bytes or less |
| `veneer` | Linker trampoline: `adrp`/`add`/`b` into the PLT or a finalizer |

The *What it does* column gives the calls and the literals found in the function body. Names are mangled in the binary; the tables show the demangled form.

## Spot checks

Eleven functions were read instruction by instruction against the listing:

| Function | Checked result |
|---|---|
| `exynos_v4l2_close` | A negative fd logs and returns -1; otherwise it tail-calls `close`. |
| `exynos_v4l2_s_fmt` | 16 bytes: loads `VIDIOC_S_FMT` (0xc0d05605), then jumps into `exynos_v4l2_try_fmt+0x10`. Not a plain wrapper. |
| `exynos_subdev_get_node_num` | Scans 64 `/dev/v4l-subdev%d` nodes, compares the sensor name with `/sys/class/video4linux/v4l-subdev%d/name`; tag `libexynosv4l2-subdev`. |
| `MmapDevice::Mmap` | Opens the node when the stored fd is negative, then `mmap`, then logs address and size. |
| `SysfsNode::GetValue` | `fopen`, `fscanf("%lu")`, `fclose`; logs the path and the value. |
| `HalCameraMetadata::Create` | 56-byte object; vtable at 0, mutex at 8, metadata pointer at 0x30. |
| `HalCameraMetadata::Get` | Locks the mutex at +8, calls `find_camera_metadata_ro_entry`, unlocks; -22 on a null out pointer. |
| `CameraProvider::Create` | Moves the HWL out of the `unique_ptr`, calls `Initialize`, frees on failure. `Initialize` stores the HWL at +0x20. |
| `CreateCameraProviderHwl` | Returns `SamsungCameraProviderImpl::Create()` by value; no other work. |
| `ColorFormat::convertPixelFormatV4l2ToHal` | Asks `SbwcColorFormat` first, then a jump table over FourCC values; logs unmatched codes. |
| `Log::v` | Checks the level, then `__android_log_vprint` with a timestamp and thread prefix. |
| `SamsungCameraProviderImpl::Initialize` | Calls `hw_get_module("camera.unihal")` first, falls back to `hw_get_module("camera")`, and logs which module loaded. |

These checks changed six descriptions: the metadata object layout, `CameraProvider::Create`, `exynos_v4l2_s_fmt`, the `Mmap` open path, and the `Log::v`/`ColorFormat` entries, and the HAL module load order. They also found a resolver fault: objdump gave wrong names for PLT calls in `libexynos_sensor_interface.so`, `libsamsungcamerahal.so` and `libsamsungcamerahwl_impl.so`, for example `__next_prime` for `fclose`. The PLT map in step 3 fixes it. Two category rules were also tightened: `log-only` now means every call is a log or trace call, and `v4l2-ioctl` needs a real `ioctl` call.

## Limits of this analysis

- The binaries are stripped of `.symtab`; names come from the dynamic symbol table, which these Samsung builds keep for exported C++ classes. Static (internal) functions keep names too, because they are exported.
- A call through a virtual table is `blr x8`. The listing does not show the target, so the description of such a function names the object and the interface, not the callee.
- Control flow is described from symbols, called API, literals and data structure offsets. Behaviour that depends on runtime configuration files is marked as such.
- No code was run. Nothing was executed on a device.
