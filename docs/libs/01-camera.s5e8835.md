# camera.s5e8835.so

SoC camera3 HAL module for Exynos s5e8835: pipeline, scenarios, processors, sensors.

## File facts

| Item | Value |
|---|---|
| Stage | SoC HAL module (last software stage before the kernel) |
| File size | 5.7 MB |
| Code (`.text`) | 3.3 MB |
| Functions found | 6514 |
| Exported functions (`dynsym`) | 6513 |
| Imported symbols | 353 |
| Build ID | `6ae728feee12ba70192c97f59f4cdf38` |
| Android API | 33 |
| SONAME | `camera.s5e8835.so` |

Dependencies (`DT_NEEDED`): `libutils.so`, `libhardware.so`, `libcutils.so`, `libbase.so`, `liblog.so`, `libui.so`, `libcamera_metadata.so`, `libutilscallstack.so`, `libexynosutils.so`, `libhwjpeg.so`, `libexynosv4l2.so`, `libion.so`, `libion_exynos.so`, `libsync.so`, `libcsc.so`, `libexynosgraphicbuffer.so`, `libsensorndkbridge.so`, `libIRTA.so`, `libepicoperator.so`, `libfloatingfeature.so`, `libvpl.so`, `libexpat.so`, `libremosaic_wrapper.so`, `libremosaiclib.so`, `libsemseg.so`, `libuniapi.so`, `libuniplugin.so`, `libsensorlistener.so`, `libsecril-client.so`, `libhypervintf.so`, `libbinder.so`, `libsecnativefeature.so`, `vendor.samsung.hardware.thermal@1.0.so`, `libhidlbase.so`, `libhwjsqz.so`, `libsec2lsi_conversion.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

`camera.s5e8835.so` is the `hw_module_t` camera HAL for the Exynos s5e8835
SoC. The camera service loads it by module ID `camera`. It provides the
`camera3_device_ops` callbacks (`HAL3_camera_device_*`) and the `camera_module`
callbacks (`set_callbacks`, `get_number_of_cameras`, `get_camera_info`).

The code is 3.4 MB of AArch64 in 6,514 functions. It imports 354 symbols from 40
libraries. No `.symtab` is present, but the dynamic symbol table keeps the names of
exported C++ classes, so almost every function keeps its name.

## Structure in six blocks

1. **Base utilities (0x1b1020 – 0x1b7fff).** `Log`, `AutoTimer`, `Backtrace`,
   `Mutex`, `DataMap`, `IntegerHash`, `Task`, `TaskPool`, `TaskThread`, `Looper`.
   These are plain Samsung helper classes: logging with a tag and a file/line,
   a typed map keyed by `int`, a hash of integer keys.
2. **Metadata and properties.** `CameraProperty` (214 functions) and
   `VendorCameraProperty` (267) hold defaults, setfile keys and feature flags.
   `CameraProperty::getFirstEntry` and `VendorCameraProperty::setInternal` read
   values that come from XML setfiles and `libsecnativefeature`.
3. **Frame model.** `Frame` (320), `FrameGroup` (77), `VendorFrame` (96), `Image`/
   `ImageImpl` (112), `BatchFrame`, `RequestManager` (67), `CaptureController` (42),
   `MetaCache`. A `Frame` is one capture; a `FrameGroup` is a set of frames that
   share a pipeline run.
4. **Scenario layer.** `Scenario` (58), `ScenarioCore` (50), `VendorCameraScenario`
   (218), `VendorCameraSecureScenario` (42), `VendorCaptureFrameSelector` (67) and
   `SepImageManagerPlan` (60). A scenario decides which processors run for a
   capture type (preview, still, video, secure, remosaic).
5. **Processing.** `ProcessorGroupController` (64) creates and starts the processor
   groups. `SensorHWProcessorImpl` (51), `HWProcessor`, `HWProcessorGroup`,
   `ImageManagerPlan`/`ImageManagerGroup`, `SensorStreamController`,
   `ReprocessStreamController` (35), `QosController` (36), `ImageSizeUtil` (41).
   Processors are the image blocks: sensor, 3AA/ISP, scaler, remosaic, DOF, JPEG,
   denoise, motion estimation, SSM auto trigger.
6. **HAL glue and vendor data.** `CameraManager` (36) maps `camera3_device_t` calls
   to a `Camera` attribute object, `TorchLight` handles flash, `VendorSensor*`
   classes describe each image sensor, `SecPluginLoader`/`PluginNode` load
   processor plugins, `UniPluginUtil` bridges the UniHAL plugin API.
   `Product`, `SensorName` and `VendorSemFloatingFeature` supply per-product
   configuration.

## The capture path, from the symbols

`CameraManager::open` (0x272b10) looks up or creates the `CameraAttribute` object
for the requested camera ID, calls `CameraManager::getOrCreateCameraAttribute`,
and fills a `hw_device_t` whose ops are the `HAL3_camera_device_*` functions.
`moduleInitialize` (0x2723b0) starts the thread pool and the pre-loader.
`configureStreams` (0x2744e0) passes the `camera3_stream_configuration` to the
`Camera` object, which builds the stream set and calls `ImageManagerPlan::initialize`
(0x3892f0). `processCaptureRequest` (0x274770) calls
`RequestManager::createCaptureRequestInfo` (0x293bc0), then hands the request to the
scenario, which builds frames and calls `ProcessorGroupController::create`
(0x4042c0) and `start`. Results return through `CaptureController` and
`CameraDeviceSession` callbacks.

## Bayer and raw capture

The Bayer formats, the raw output stream, remosaic (hardware and software), SW binning,
pure Bayer and the Bayer crop fields have their own page:
[Raw capture and Bayer processing](../11-raw-and-bayer.md).

## Tracing and debug support

`Trace`/`FunctionStartToEndTracer` write Perfetto/atrace slices. `Backtrace` and
`MemoryProfiler` exist for debug builds. `VendorDebugInfoPrinter` prints capture
state, and `QosScenario` requests CPU/GPU boosts through `VendorHidlThermal` and the
Samsung SSRM interface.

## Size picture

| Module (class prefix) | Functions | Bytes |
|---|---|---|
| `std` and CRT helpers | 474 | 445,572 |
| `Frame` | 320 | 59,872 |
| `VendorCameraProperty` | 267 | 55,024 |
| `VendorCameraScenario` | 218 | 235,264 |
| `CameraProperty` | 214 | 24,656 |
| `VendorFrame` | 96 | 3,696 |
| `FrameGroup` | 77 | 11,984 |
| `RequestManager` | 67 | 21,568 |
| `VendorCaptureFrameSelector` | 67 | 108,272 |
| `ProcessorGroupController` | 64 | 50,592 |
| `SepImageManagerPlan` | 60 | 35,184 |
| `Scenario` | 58 | 40,112 |
| `VendorSensor*` (all sensors) | 55 | 23,216 |

Exact per-function data is in the catalogue.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x272b10` | 1584 | `CameraManager::open(HalCameraAttributeInfo const&, hw_module_t const*, char const*, hw_device_t**, CameraCall…` | Module open: finds or creates the CameraAttribute for a camera ID, builds the hw_device_t and the HAL3 ops table. |
| `0x2723b0` | 544 | `CameraManager::moduleInitialize()` | Module init: starts workers, pre-loader and HAL init thread. |
| `0x274e10` | 528 | `CameraManager::constructDefaultRequestSettings(camera3_device const*, int)` | Builds the default metadata for a request template (preview, still, video). |
| `0x2744e0` | 656 | `CameraManager::configureStreams(camera3_device const*, camera3_stream_configuration*)` | configure_streams: validates and installs the stream configuration. |
| `0x274770` | 1696 | `CameraManager::processCaptureRequest(camera3_device const*, std::__1::shared_ptr<CaptureRequestInfo>&)` | process_capture_request: builds a CaptureRequestInfo and runs the scenario. |
| `0x293bc0` | 832 | `RequestManager::createCaptureRequestInfo(camera3_capture_request*, std::__1::shared_ptr<CaptureRequestInfo>&,…` | Wraps a camera3_capture_request into a CaptureRequestInfo (shared_ptr). |
| `0x4042c0` | 2128 | `ProcessorGroupController::create(DataMap&)` | Creates the processor groups for the selected plan. |
| `0x219b90` | 2032 | `SensorHWProcessorImpl::initialize(CameraSensorInitialInfo const&)` | SensorHWProcessorImpl::initialize: sets the sensor mode for the capture. |
| `0x3892f0` | 3216 | `ImageManagerPlan::initialize(StreamAttributeInfo const* const*, unsigned int, int, int)` | ImageManagerPlan::initialize: builds the image plan (streams, sizes, formats). |
| `0x1b41b0` | 656 | `Log::v(char const*, char const*, ...)` | Log::v: builds a va_list, checks the configured level, then calls __android_log_vprint with a timestamp, thread id and level letter (V/D/I/W/E) prefix. |
| `0x1b4b30` | 96 | `Mutex::lock()` | Mutex::lock: pthread mutex wrapper with error logging. |
| `0x1bdd50` | 1312 | `ColorFormat::convertPixelFormatV4l2ToHal(unsigned int)` | Maps a V4L2 FourCC to a HAL pixel format: asks SbwcColorFormat first, then a jump table over FourCC values; logs unmatched codes. |
| `0x2754f0` | 400 | `CameraManager::control_torch_flash(char const*, bool, int)` | Torch control: sets flash strength through the torch object. |

## Code layout by module

5546 modules visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `std/CRT` | 474 | 445572 |
| `android::hardware::camera` | 76 | 16896 |
| `void std::__1` | 54 | 35936 |
| `android::SortedVector<android` | 42 | 3248 |
| `android::hardware::camera2` | 23 | 5568 |
| `unsigned long std::__1` | 8 | 2816 |
| `TaskBase::Debug` | 7 | 256 |
| `QosScenario::getFreq` | 6 | 1104 |
| `android::Vector<unsigned int>` | 6 | 368 |
| `Property::getInternal` | 5 | 1104 |
| `Property::setInternal` | 5 | 832 |
| `Property::getVectorInternal` | 5 | 2032 |
| `Property::setVectorInternal` | 5 | 2960 |
| `ImageManagerUtil::generateImageManagerConfiguration` | 5 | 1216 |
| `DeviceNodeStreamMetaUtil::appendCapture` | 5 | 7536 |
| `FunctionStartToEndTracer::FunctionStartToEndTracer` | 4 | 1264 |
| `Trace::begin` | 3 | 544 |
| `Trace::end` | 3 | 544 |
| `Trace::scope` | 3 | 736 |
| `Trace::start` | 3 | 592 |
| `Trace::finish` | 3 | 592 |
| `Trace::instant` | 3 | 544 |
| `Trace::addEventToEventBuffer` | 3 | 1120 |
| `DynamicBatchImageManager::alloc` | 3 | 4512 |
| `MetadataConstructor::construct` | 3 | 1776 |

Function categories: logic+log 2319, logic 2257, veneer 1198, destructor 310, metadata 200, log-only 146, constructor 71, v4l2-ioctl 13.

## Full function list

All 6514 functions, with address, size, category and the resolved description: [../catalogue/camera.s5e8835.md](../catalogue/camera.s5e8835.md). The raw machine listing is [../../analysis/disasm/camera.s5e8835.s](../../analysis/disasm/camera.s5e8835.s).

## Analysis notes and limits

- The dynamic symbol table holds 7,301 function symbols. They cover 6,513
  distinct addresses, because constructors and weak aliases share an address.
  6,514 code bodies are listed here, which is all code in `.text`.
- Many functions are heap/string helpers from libc++ that Samsung exported. They are
  listed under the `std/CRT` module and are not specific to the camera.
- The processor plug-in boundaries (`SecPluginLoader`) are dynamic, so the chain
  from plugin name to code is not visible statically. The library loads
  `libuniapi.so`, `libuniplugin.so`, `libvpl.so`, `libsemseg.so` and others from
  `DT_NEEDED`.
