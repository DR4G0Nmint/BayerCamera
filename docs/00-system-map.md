# System map

These seven shared objects are the camera stack of a Samsung `a26` (Galaxy A26 5G,
Exynos 1380 / SoC name `s5e8835`) with Android 13/14 binaries. They form one chain:
the camera service talks AIDL to a vendor provider service, the provider calls a
HAL vendor layer, and that layer loads the SoC camera HAL module.

```
  cameraserver (system)
        |  AIDL  android.hardware.camera.provider-V1-ndk
        v
  vendor.samsung.hardware.camera.provider-service_64      (host process, not a .so)
        |  links CameraProvider::Create / ::GetCameraIdList / ::SetCallback
        v
  libsamsungcamerahal.so        AIDL wrapper: CameraProvider, CameraDevice,
        |                       CameraDeviceSession -> *Hwl interfaces
        |  CameraProviderHwl / CameraDeviceHwl / CameraDeviceSessionHwl
        v
  libsamsungcamerahwl_impl.so   HWL implementation over the legacy
        |                       camera_module_t / camera3_device_t API
        |  hw_get_module("camera.unihal"), else ("camera")
        v
  camera.s5e8835.so             SoC camera HAL module: pipeline, scenarios,
        |                       processors, vendor sensors, plugin loader
        |  V4L2 ioctl + sensor nodes
        v
  libexynosv4l2.so              ioctl wrappers for /dev/video* and subdevs
  libexynos_sensor_interface.so sensor ring buffer, mmap device, sysfs nodes

  shared helpers: libsamsungcamerahalutils.so (camera metadata, vendor tags)
  stub:           camera.unihal.default.so (no code)
```

## Layers in order of control

| Layer | Library | What it owns |
|---|---|---|
| AIDL surface | `libsamsungcamerahal.so` | The AIDL provider/device/session objects. It keeps no camera logic: it forwards each call to an `*Hwl` object and logs the result. |
| HAL vendor layer | `libsamsungcamerahwl_impl.so` | `SamsungCameraProviderImpl`, `SamsungCameraDeviceImpl`, `SamsungCameraDeviceSessionImpl`. It speaks `camera_module_t`/`camera3_device_t`, imports gralloc buffers, batches results, and calls the SoC HAL. |
| SoC HAL module | `camera.s5e8835.so` | The camera3 HAL for Exynos s5e8835. It builds frames, picks a scenario, runs processors (sensor, ISP, post-processing, JPEG), and drives the vendor sensors. |
| V4L2 helper | `libexynosv4l2.so` | One function per ioctl. No state. |
| Sensor helper | `libexynos_sensor_interface.so` | Sensor event ring buffer, mmap of sensor device nodes, sysfs reads. |
| Utilities | `libsamsungcamerahalutils.so` | `HalCameraMetadata` (a C++ wrapper over `camera_metadata_t`) and `VendorTagManager`. |

## One capture request through the stack

1. The camera service calls `ProcessCaptureRequest` on the AIDL session.
2. `CameraDeviceSession::ProcessCaptureRequest` (libsamsungcamerahal) calls the
   session HWL and logs an error if it fails.
3. `SamsungCameraDeviceSessionImpl::processOneCaptureRequest` (hwl_impl) imports the
   stream buffers as `native_handle` and passes a `camera3_capture_request` to the
   SoC HAL.
4. `CameraManager::processCaptureRequest` (camera.s5e8835) creates a
   `CaptureRequestInfo`, and `RequestManager` registers it.
5. A scenario object (`VendorCameraScenario` and subclasses) builds a `Frame` and a
   `FrameGroup`. `ProcessorGroupController` runs the processor chain.
6. Results go back through `ProcessCaptureResult` and the `ResultBatcher` in
   hwl_impl, which holds frames until the partial-result count is reached.

## Findings that matter for reading the code

- **The AIDL layer is nearly empty.** Almost every function in
  `libsamsungcamerahal.so` starts a trace slice, calls the HWL through a virtual
  table (`blr x8`) and logs the error. A static listing shows no direct callee.
- **Two independent HAL generations live in the tree.** The old
  `android::ExynosCamera*` classes are absent here; `camera.s5e8835.so` uses the new
  `Frame`/`Scenario`/`Processor` design (Samsung calls this "UniHAL").
- **Vendor sensors are compiled in**, not read from a file: `VendorSensorS5KJN1`,
  `VendorSensorS5K4HA`, `VendorSensorIMX258`, `VendorSensorGC02M1`, plus generic
  classes `VendorSensorA`/`VendorSensorP` and a sensor-name table with 30 Samsung,
  Sony and SK hynix part numbers.
- **The plugin loader is dynamic.** `SecPluginLoader`/`PluginNode` load
  `libuniapi.so`/`libuniplugin.so` and processor libraries at run time.
- **Metadata is handled by one class.** Every metadata read and write in the upper
  three layers goes through `HalCameraMetadata`.
