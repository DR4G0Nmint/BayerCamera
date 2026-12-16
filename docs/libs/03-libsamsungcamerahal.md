# libsamsungcamerahal.so

AIDL provider, device and session objects. Thin forwarders to the HWL interfaces.

## File facts

| Item | Value |
|---|---|
| Stage | AIDL wrapper (first stage above the vendor service) |
| File size | 57.1 KB |
| Code (`.text`) | 27.6 KB |
| Functions found | 55 |
| Exported functions (`dynsym`) | 54 |
| Imported symbols | 37 |
| Build ID | `703a5a0995ab90f5dc592824aefdcb20` |
| Android API | 33 |
| SONAME | `libsamsungcamerahal.so` |

Dependencies (`DT_NEEDED`): `android.hardware.camera.device-V1-ndk.so`, `android.hardware.camera.common-V1-ndk.so`, `android.hardware.camera.provider-V1-ndk.so`, `android.hardware.graphics.mapper@2.0.so`, `android.hardware.graphics.mapper@3.0.so`, `android.hardware.graphics.mapper@4.0.so`, `lib_profiler.so`, `libbase.so`, `libcamera_metadata.so`, `libcutils.so`, `libsamsungcamerahalutils.so`, `libhidlbase.so`, `liblog.so`, `libmeminfo.so`, `libutils.so`, `libsync.so`, `libhardware.so`, `libfmq.so`, `libgralloctypes.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

This is the AIDL-facing layer of the vendor camera provider. The provider
service binary (`vendor.samsung.hardware.camera.provider-service_64`) links
`CameraProvider::Create`, `SetCallback`, `GetCameraIdList`, `GetVendorTags`,
`TriggerDeferredCallbacks` and `CreateCameraDevice` from this library.

The two classes `CameraProvider`, `CameraDevice` and `CameraDeviceSession`
implement `android.hardware.camera.provider-V1-ndk` and
`android.hardware.camera.device-V1-ndk`. They own an `*Hwl` object
(`std::unique_ptr<CameraProviderHwl>` and so on) and forward every call to it.

## Forwarding pattern

A typical function is 112 to 496 bytes:

1. `atrace_get_enabled_tags` / `atrace_begin_body` — start a trace slice.
2. `operator new` for the result object, then a virtual call into the HWL.
3. On a non-zero return: `strerror(-result)` and one `__android_log_print` call.
4. Destroy the temporary and return the status.

For that reason 12 of the 55 functions are marked `log-only` and 21 more
`logic+log`. The visible work is the trace, the virtual call and the log. The call
target is a vtable slot, for example `ldr x8, [x0]; ldr x8, [x8, #32]; blr x8`
in `CameraProvider::Initialize` (0x8260), which calls the HWL `Initialize` with
`this + 0xc0`.

## Visible behaviour

| Function | What it does |
|---|---|
| `CameraProvider::Create` (0x8100) | Allocates a 224-byte `CameraProvider`, moves the HWL out of the passed `unique_ptr`, calls `Initialize(this, hwl)`, destroys the object and logs `strerror` on failure. |
| `CameraProvider::CreateHwl` (0x83e0) | Asks the installed HWL factory for a provider object. `Initialize` (0x8260) then stores it at offset 0x20 and calls its virtual `Initialize` with the block at `this + 0xc0`. |
| `CameraProvider::GetVendorTags` | Returns the tag sections that `VendorTagManager` collected. |
| `CameraDevice::CreateCameraDeviceSession` (0x56d0) | Creates a session object and calls the session HWL. |
| `CameraDeviceSession::SetSessionCallback` (0x6440) | Stores the callback struct (inflight result, notify, buffer request). |
| `CameraDeviceSession::SignalStreamFlush` (0x6bb0) | The largest function here (4,976 bytes): keeps per-stream flush state, a `DefaultPhysicalCamId` map and hybrid-camera rules, and waits for in-flight captures. |

The sensor-facing side of these objects comes from
`libsamsungcamerahwl_impl.so`; the metadata objects are `HalCameraMetadata` from
`libsamsungcamerahalutils.so`.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x8100` | 352 | `android::samsung_camera_hal::CameraProvider::Create(std::__1::unique_ptr<android::samsung_camera_hal::CameraP…` | CameraProvider::Create: allocate 224 B, move the HWL out of the unique_ptr, call Initialize, free and log strerror on failure. |
| `0x8260` | 384 | `android::samsung_camera_hal::CameraProvider::Initialize(std::__1::unique_ptr<android::samsung_camera_hal::Cam…` | CameraProvider::Initialize: store the HWL at +0x20, call its virtual Initialize with this+0xc0, log strerror on failure. |
| `0x83e0` | 416 | `android::samsung_camera_hal::CameraProvider::CreateHwl(std::__1::unique_ptr<android::samsung_camera_hal::Came…` | CameraProvider::CreateHwl: get the provider implementation object. |
| `0x56d0` | 496 | `android::samsung_camera_hal::CameraDevice::CreateCameraDeviceSession(std::__1::unique_ptr<android::samsung_ca…` | CameraDevice::CreateCameraDeviceSession: create and initialise a session. |
| `0x6440` | 736 | `android::samsung_camera_hal::CameraDeviceSession::SetSessionCallback(android::samsung_camera_hal::CameraDevic…` | CameraDeviceSession::SetSessionCallback: store the framework callbacks. |
| `0x6bb0` | 4976 | `android::samsung_camera_hal::CameraDeviceSession::SignalStreamFlush(std::__1::vector<int, std::__1::allocator…` | SignalStreamFlush: per-stream flush bookkeeping for hybrid and logical cameras. |
| `0x5dd0` | 912 | `android::samsung_camera_hal::CameraDeviceSession::InitializeCallbacks()` | InitializeCallbacks: build the internal result/notify callback objects. |
| `0x59b0` | 400 | `android::samsung_camera_hal::CameraDevice::GetProfiler(unsigned int, int)` | GetProfiler: returns the profiler object for this camera. |

## Code layout by module

3 modules visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `android::samsung_camera_hal` | 51 | 19024 |
| `std/CRT` | 3 | 5408 |
| `void std::__1` | 1 | 3804 |

Function categories: logic+log 21, logic 13, log-only 12, destructor 6, veneer 2, metadata 1.

## Full function list

All 55 functions, with address, size, category and the resolved description: [../catalogue/libsamsungcamerahal.md](../catalogue/libsamsungcamerahal.md). The raw machine listing is [../../analysis/disasm/libsamsungcamerahal.s](../../analysis/disasm/libsamsungcamerahal.s).

## Analysis notes and limits

- All camera work happens through virtual calls. A static listing cannot follow
  them, so each such function is described by its object, its arguments and its
  error path, not by the callee.
- `CameraProvider::~CameraProvider` (0x7f20) is the only function with the tag
  `AIDL_CameraProvider`; the rest use the HWL tag.
