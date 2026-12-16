# libsamsungcamerahwl_impl.so

HAL vendor layer: implements the `*Hwl` interfaces over `camera_module_t` and `camera3_device_t`.

## File facts

| Item | Value |
|---|---|
| Stage | HAL vendor layer between the AIDL wrapper and the SoC module |
| File size | 311.2 KB |
| Code (`.text`) | 153.5 KB |
| Functions found | 479 |
| Exported functions (`dynsym`) | 478 |
| Imported symbols | 154 |
| Build ID | `3c1993c965c32d8cfd6c271cc0b5a22e` |
| Android API | 33 |
| SONAME | `libsamsungcamerahwl_impl.so` |

Dependencies (`DT_NEEDED`): `android.hardware.camera.device-V1-ndk.so`, `android.hardware.camera.common-V1-ndk.so`, `android.hardware.camera.provider-V1-ndk.so`, `android.hardware.graphics.mapper@2.0.so`, `android.hardware.graphics.mapper@3.0.so`, `android.hardware.graphics.mapper@4.0.so`, `lib_profiler.so`, `libbase.so`, `libcamera_metadata.so`, `libcutils.so`, `libsamsungcamerahalutils.so`, `libhidlbase.so`, `liblog.so`, `libmeminfo.so`, `libutils.so`, `libsync.so`, `libhardware.so`, `libfmq.so`, `libgralloctypes.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

This library implements the three HWL interfaces that `libsamsungcamerahal.so`
declares: `CameraProviderHwl`, `CameraDeviceHwl`, `CameraDeviceSessionHwl`. It
reaches the physical camera through `hw_get_module`. It asks for
`camera.unihal` first and logs `"UniHAL is loaded"` on success. If that module is
missing it asks for `camera` and logs `"UniHAL is not loaded"`. `camera.unihal` is
not in this folder, so this device uses the second path, and the normal loader
rule resolves `camera` to `camera.s5e8835.so`.

It also contains the Android helper classes `CameraModule` and
`CameraMetadata` from `android.hardware.camera.common.V1_0::helper`, so a large
part of its code is vendor-tag filtering, characteristic merging and open-error
mapping.

## Three objects

**`SamsungCameraProviderImpl` (provider).** `Create` (0x37370) is the factory and
`CreateCameraProviderHwl` (0x37320) is the C entry point the wrapper calls.
`Initialize` (0x38010) loads the HAL module (see above), wraps the `camera_module_t`
in an `android::sp<CameraModule>`, and installs `camera_module_callbacks` with
`sCameraDeviceStatusChange` (0x37790) and `sTorchModeStatusChange` (0x37ab0).
`setUpVendorTags` (0x38780) takes `vendor_tag_ops` from the module, builds a
`VendorTagDescriptor`, sets it as the global descriptor, then copies the section
names into its own list. `InitializeVendorTags` (0x38470) clears the global
descriptor and calls `setUpVendorTags`.
`GetCameraIdList` (0x38f20) filters the physical ID list, and
`GetCameraIdListAll` (0x39010) adds hidden and logical IDs.

**`SamsungCameraDeviceImpl` (device).** Built from a `CameraModule` handle, a camera
ID and a property list. `GetCameraCharacteristics` (0x23b60) reads `camera_info` and
the static metadata for the ID and adds keys the framework expects.
`CreateCameraDeviceSessionHwl` (0x23fb0) opens the camera3 device.
Torch functions map the HAL torch API to `camera_module` torch calls, including
strength levels.

**`SamsungCameraDeviceSessionImpl` (session).** This is the busy part: 53 visible
functions. It converts `camera3_stream_configuration` into its internal stream
table (`ConfigureStreams` 0x29360), imports buffers with
`importBuffer` (0x299a0) and returns them, converts a `CaptureRequest` into a
`camera3_capture_request` (`importRequestImpl` 0x29d20), sends it
(`processOneCaptureRequest` 0x2aa70), and turns results back
(`constructCaptureResult` 0x2be40). `ResultBatcher` collects partial results and
holds them until `numPartialResults` frames arrive. `SignalStreamFlush` (0x2ffa0)
and `Close` (0x2b980) drain in-flight work.

## Data flow inside one request

```
importRequestImpl        camera3_capture_request
   -> processOneCaptureRequest
      -> CameraManager::processCaptureRequest (in camera.s5e8835.so)
         ... HAL runs ...
      <- sProcessCaptureResult  (camera3_callback_ops)
   -> constructCaptureResult
   -> ResultBatcher -> callback to libsamsungcamerahal
```

## Notes

- The buffer key for pending buffers is a `native_handle const*` hash map, so the
  session tracks buffers by gralloc handle.
- `shouldFreeBufEarly` and `cleanupInflightFences` show the release-fence policy:
  buffers are freed when the fence closes, not when the result is sent.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x37320` | 80 | `CreateCameraProviderHwl` | C factory: returns the result of SamsungCameraProviderImpl::Create() by value. |
| `0x37370` | 416 | `android::samsung_camera_hal::SamsungCameraProviderImpl::Create()` | SamsungCameraProviderImpl::Create: allocates and initialises the provider. |
| `0x38010` | 1120 | `android::samsung_camera_hal::SamsungCameraProviderImpl::Initialize()` | Initialize: tries hw_get_module("camera.unihal"), falls back to "camera", logs which one loaded, wraps it in a CameraModule sp. |
| `0x38780` | 1184 | `android::samsung_camera_hal::SamsungCameraProviderImpl::setUpVendorTags()` | setUpVendorTags: builds a VendorTagDescriptor from the module's vendor_tag_ops, sets it as global, copies the section names. |
| `0x39010` | 736 | `android::samsung_camera_hal::SamsungCameraProviderImpl::GetCameraIdListAll(std::__1::vector<unsigned int, std…` | GetCameraIdListAll: enumerates physical, hidden and logical cameras. |
| `0x23b60` | 240 | `android::samsung_camera_hal::SamsungCameraDeviceImpl::GetCameraCharacteristics(std::__1::unique_ptr<android::…` | GetCameraCharacteristics: builds the static metadata for a camera. |
| `0x23fb0` | 704 | `android::samsung_camera_hal::SamsungCameraDeviceImpl::CreateCameraDeviceSessionHwl(std::__1::unique_ptr<andro…` | Opens the camera3 device and creates the session object. |
| `0x299a0` | 880 | `android::samsung_camera_hal::SamsungCameraDeviceSessionImpl::importBuffer(int, unsigned long, native_handle c…` | importBuffer: converts native_handle buffers to camera3_stream_buffer. |
| `0x29d20` | 2448 | `android::samsung_camera_hal::SamsungCameraDeviceSessionImpl::importRequestImpl(android::samsung_camera_hal::C…` | importRequestImpl: converts a CaptureRequest to camera3_capture_request. |
| `0x2aa70` | 3120 | `android::samsung_camera_hal::SamsungCameraDeviceSessionImpl::processOneCaptureRequest(android::samsung_camera…` | processOneCaptureRequest: submits one request and handles errors. |
| `0x2be40` | 2608 | `android::samsung_camera_hal::SamsungCameraDeviceSessionImpl::constructCaptureResult(android::samsung_camera_h…` | constructCaptureResult: builds the camera3_capture_result for the framework. |
| `0x2ffa0` | 816 | `android::samsung_camera_hal::SamsungCameraDeviceSessionImpl::SignalStreamFlush(std::__1::vector<int, std::__1…` | SignalStreamFlush: aborts queued work for the listed streams. |
| `0x23560` | 176 | `android::samsung_camera_hal::SamsungCameraDeviceImpl::GetDefaultTorchStrengthLevel() const` | GetDefaultTorchStrengthLevel / GetMaxTorchStrengthLevel path. |

## Code layout by module

18 modules visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `std/CRT` | 119 | 40988 |
| `android::samsung_camera_hal` | 118 | 61472 |
| `android::hardware::camera` | 91 | 25584 |
| `android::SortedVector<android` | 56 | 5216 |
| `android::hardware::camera2` | 23 | 5568 |
| `void std::__1` | 20 | 10896 |
| `android::SortedVector<std` | 14 | 1808 |
| `android::SortedVector<unsigned int>` | 7 | 464 |
| `android::Vector<int>` | 6 | 432 |
| `android::Vector<unsigned char>` | 6 | 400 |
| `android::Vector<unsigned int>` | 6 | 368 |
| `android::hardware::graphics` | 3 | 1200 |
| `bool android::hardware` | 3 | 1104 |
| `android::MadviseFileForRange` | 2 | 640 |
| `android::sp<android` | 2 | 256 |
| `unsigned long std::__1` | 1 | 288 |
| `CreateCameraProviderHwl` | 1 | 80 |
| `isSamsungHiddenIds` | 1 | 384 |

Function categories: logic 262, logic+log 66, metadata 66, veneer 42, log-only 25, destructor 14, constructor 4.

## Full function list

All 479 functions, with address, size, category and the resolved description: [../catalogue/libsamsungcamerahwl_impl.md](../catalogue/libsamsungcamerahwl_impl.md). The raw machine listing is [../../analysis/disasm/libsamsungcamerahwl_impl.s](../../analysis/disasm/libsamsungcamerahwl_impl.s).

## Analysis notes and limits

- The file mixes Samsung code with the AOSP `camera.common` helper; 119 functions
  are libc++/AOSP helpers, listed under `std/CRT`.
- Calls into the camera3 HAL go through `camera3_device_t` function pointers, so the
  direct callee is `blr` and the descriptions name the operation, not the target.
