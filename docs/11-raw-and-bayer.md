# Raw capture and Bayer processing

This page collects everything in these seven libraries that touches Bayer data and
raw capture. Almost all of it is in `camera.s5e8835.so`: 258 of its 6,514 functions
have Bayer, raw, remosaic, binning or PAF in the demangled name. The count leaves out
`drawDebugOSD`, where "raw" is part of "draw". The other six libraries have
no Bayer code. `libsamsungcamerahwl_impl.so` only has the RAW request template
(`constructDefaultRequestSettingsRaw`, 0x26cc0).

## Words used on this page

| Word | Meaning here |
|---|---|
| Bayer | The red/green/blue colour filter pattern on the sensor. Each pixel records one colour. |
| Raw frame | The sensor output before colour conversion: one value per pixel. |
| CFA | Colour filter array. `getColorFilterArrangement` tells which of the four patterns the sensor uses. |
| Remosaic | Rebuilding a normal Bayer pattern (or full colour) from a shifted or high-resolution sensor readout. |
| Binning | Combining neighbouring pixels into one, to get a smaller image with less noise. |
| SBWC | Samsung bandwidth compression: a compressed buffer layout used for Bayer and YUV frames. |
| PAF | The name Samsung uses for the phase-detect autofocus resource (`PafResourceManager`). |
| Pure Bayer / pure raw | The raw frame copied unchanged from the sensor, before any processing. |

## Where raw data enters the HAL

The sensor is a V4L2 video node. `CameraSensorNodeFactory::bayerVid` (0x257020) and
`bayerAebVid` (0x257160) give the node number for a processor type. `SensorHWProcessor`
and its implementation set the sensor stream up, and
`SensorHWProcessorImpl::setDualFpsBayerInfo` (0x21fbe0) passes the Bayer size for the
dual-frame-rate mode. `SensorLmeHWProcessorGroup` and
`SensorPreImageRtaHWProcessorGroup` forward the same call (0x24abb0, 0x24e8f0).

`DeviceNode` and `CameraSensorNodeFactory` name the per-sensor video nodes; the
strings `/dev/video12` and `/dev/video13` are present, so the Bayer outputs come from
fixed video nodes as well as the sensor subdev.

## Bayer formats the HAL knows

`ColorFormat::getBayerBufferSize` (0x1bfc60) and
`VendorMetadataUtils::getRawSensorInfoFromBayerFormat` (0x4e84a0) compare the pixel
format tag against this set. I read each constant from the instruction stream and
decoded the four characters:

| Tag | 32-bit value | Meaning |
|---|---|---|
| `BA81` | 0x31384142 | V4L2 `SBGGR8`, 8 bits per pixel |
| `BG10` | 0x30314742 | V4L2 `SGBRG10`, 10 bits in 16-bit words |
| `BG12` | 0x32314742 | V4L2 `SGBRG12` |
| `Y10 ` | 0x20303159 | V4L2 `Y10`, monochrome 10-bit |
| `GREY` | 0x59455247 | Monochrome |
| `GRBG` | 0x47425247 | Bayer pattern tag, not a V4L2 name |
| `BYR2` | 0x32525942 | Second Samsung Bayer tag; the code handles it in the same switch |
| `pBAA` | 0x41414270 | `SBGGR10P`, packed 10-bit |
| `pGAA` | 0x41414770 | `SGRBG10P` |
| `pRAA` | 0x41415270 | `SRGGB10P` |
| `pgAA` | 0x41416770 | Packed 10-bit, fourth phase |
| `pBCC` | 0x43434270 | `SBGGR12P`, packed 12-bit |
| `pGCC` | 0x43434770 | Packed 12-bit |
| `pRCC` | 0x43435270 | Packed 12-bit |
| `pgCC` | 0x43436770 | Packed 12-bit |
| `oGAA`, `oBCC`, `oRAA`, `oRCC` | 0x6f… | A second spelling of four packed tags: the code sends them to the same branch as the `p` forms |
| `AG12` | 0x32314741 | Handled in the same switch; the name matches no V4L2 format |

`ColorFormat::convertPixelFormatV4l2ToHal` (0x1bdd50) does **not** convert Bayer
formats. I decoded its 38 comparison constants and all of them are YUV or RGB
(`NV12`, `NV21`, `YU12`, `YV12`, `UYVY`, `RGB3`, `BGR3`, `XV12`, …). Bayer tags
bypass that converter; the Bayer-aware functions above handle them.

`ColorFormat::getRawPixelSize` (0x1c0170) returns bytes per pixel for a format and
uses `SoCImageBufferHelper::getBitsPerPixel` and the SBWC block sizes
(`SbwcColorFormat::getBayerBlockW/H`, 0x1dc5d0 and 0x1dc5e0).

## BYRP format note (verified with the linear hook frame)

The `pBAA` tag is named `SBGGR10P`, but a BYRP frame captured on SM-A266B with
compression off does not hold MIPI CSI-2 10-bit groups and is not BGGR.

- Each row is 5120 bytes: 5100 data bytes plus 20 padding bytes.
- The row is one contiguous little-endian bit stream. Pixel `i` occupies bits
  `10*i` to `10*i+9`. It is not the 5-byte MIPI group layout.
- The colour phase is GRBG. The BYRP stream starts one row lower than the tag
  phase (a 1-row vertical crop offset), so the 2x2 pattern shifts from BGGR to
  GRBG. Decode with GRBG (`cv2.COLOR_BayerGB2BGR`).

So the `B` in `pBAA` does not give the buffer phase for this node. The sample
frame and decoder are in `captures/`; details are in
[Getting raw on the phone](12-get-raw-on-device.md).

## Buffer size and layout

| Function | Address | What it does |
|---|---|---|
| `ColorFormat::getBayerBufferSize` | 0x1bfc60 | Returns the line length in bytes and the plane count (1) for a Bayer tag. For packed tags it rounds up: `(size * 10 + 7) >> 3` or the 12-bit form. |
| `ColorFormat::getRawPixelSize` | 0x1c0170 | Bytes per pixel for a raw format, with SBWC payload and header sizes. Logs `"Unsupported pixelFormat!!!"` and the SBWC size formula. |
| `ColorFormat::getRawByteStrideAlign` | 0x1c0150 | Stride alignment for a `ColorFormat::RawType` value. |
| `SoCImageBufferHelper::getRawByteStrideAlign` | 0x1dc390 | The same alignment, from the SoC side. |
| `ColorFormat::getRawSensorInfoFromBayerFormat` | 0x4e84a0 | Fills `RawSensorFormatInfo`: format, raw type, bits per pixel, a packed flag, and the stride. It calls `getBitsPerPixel` and `getRawByteStrideAlign`. |
| `ImageAllocPlanFactory::createSensorHWInternalPlan` | 0x3e69a0 | Creates the sensor image plan and logs `"RemosaicRaw: StreamSize (%d, %d) sensor(%d, %d)"`. |

## The raw output stream

A raw stream is an ordinary `camera3_stream` whose buffer the HAL must fill with raw
data. The frame objects track it:

| Function | Address | What it does |
|---|---|---|
| `Frame::hasRawOutputStream` | 0x30cdd0 | True when the request has a raw stream. |
| `Frame::getRawOutputBuffer` / `getRawOutputBufferIndex` | 0x30c4a0 / 0x30c460 | The raw buffer and its stream index. |
| `Frame::getDepthRawOutputBuffer` / `…Index` | 0x30c4f0 / 0x30c4d0 | The same for a depth raw stream. |
| `FrameGroup::getRawOutputBuffer` / `…Index` | 0x319df0 / 0x319be0 | The same at group level. |
| `Frame::setRequestedRawType` / `getRequestedRawType` | 0x30e9f0 / 0x30ea00 | Stores the requested `ColorFormat::RawType`. |
| `Scenario::sendRemosaicRawOutCallback` | 0x2daf50 | If the flag is true and a raw buffer exists, sends that buffer as the raw result, then calls `sendAllResult`. |
| `VendorCameraScenario::sendRawResultWithoutReprocessing` | 0x46b000 | Sends the raw buffer when no reprocessing runs. It takes a different path for requested raw type 2 and raw type 3. |
| `VendorCameraScenario::updateJpegMetadataForRawStream` | 0x445360 | Writes the JPEG-side metadata for a request that also has a raw stream. |
| `VendorCameraScenario::checkRawDepthSize` | 0x42cb60 | Checks the raw and depth stream sizes against `CameraProperty`. |
| `VendorSensorProperty::isSupportedRawSize` | 0x4c3a90 | Compares a size with the sensor's supported raw sizes; logs `"Invalid raw size = %dx%d"`. |
| `CameraProperty::setRawStreamExist` / `getRawStreamExist` | 0x285150 / 0x285160 | A flag: this request has a raw stream. |

`ColorFormat::RawType` has at least four values, because the code compares the
requested type against 2 and 3. The two paths in
`sendRawResultWithoutReprocessing` differ: type 3 also checks the output buffer
count after sending.

## 12-bit raw

| Function | Address | What it does |
|---|---|---|
| `VendorCameraProperty::get12bitRawCapture` / `set12bitRawCapture` | 0x4b0820 / 0x4b0710 | Per-camera flag for 12-bit raw capture. |
| `VendorCameraProperty::check12bitRawCapture` | 0x4b05d0 | Resolves the flag; logs `"[12BitRawCapture Available] mode = %d"` in `check12BitRawCaptureAvailable`. |
| `VendorCameraProperty::check12BitRawCaptureAvailable` | 0x4af480 | Availability test for the current sensor mode. |
| `VendorCameraProperty::checkDcg12BitAvailable`, `checkAebDcg12BitAvailable`, `checkLn12BitAvailable` | 0x4af560, 0x4af510, 0x4af780 | Three 12-bit variants: DCG, AEB DCG and "Ln". DCG means dual conversion gain. The code does not say what "Ln" means. |
| `VendorCameraProperty::is12BitImageFormat` | 0x4b04c0 | Maps an image format to a 12-bit format. |
| `CameraProperty::set12bitSupport` / `get12bitSupport` | 0x285350 / 0x285360 | Cached capability flag. |
| `VendorCameraProperty::getColorFilterArrangement` | 0x4aae80 | The CFA pattern for a camera. |

## Remosaic

A remosaic capture reads the sensor at a resolution and phase that is not the normal
Bayer grid, then rebuilds it. The HAL has two engines.

### Hardware remosaic (in the sensor or 3AA path)

| Function | Address | What it does |
|---|---|---|
| `CameraProperty::isSupportRemosaicCapture` | 0x282400 | True when the camera supports remosaic. |
| `CameraProperty::setRunningRemosaicSensorSize` / `…BcropSize` and getters | 0x280e70, 0x284090, 0x284070, 0x2840a0 | The sensor size, and the Bayer crop size, while a remosaic capture runs. |
| `VendorCameraProperty::getNumOfRemosaicBayerBuffer` | 0x4ad160 | How many Bayer buffers a remosaic capture needs: 4 for the rear camera and 5 for the front when remosaic is supported. It returns 1 when a sensor attribute field at offset 7800 is not zero. |
| `VendorCameraProperty::getRemosaicCropSizeInfo` | 0x4acc00 | Crop sizes for a remosaic capture. |
| `VendorCameraProperty::getBaseSensorSizeRemosaicCrop` | 0x4b55b0 | The sensor size that the remosaic crop is taken from. |
| `VendorCameraProperty::transRemosaicCropState` | 0x4b59d0 | The remosaic crop state machine; `convertRemosaicCropState2Str` (0x4b62a0) turns the state into text. |
| `VendorFrame::setSeamlessRemosaicCropInfo`, `isSeamlessRemosaicCropModeEnabled`, `setIsRemosaicCropFrame` | 0x4c6970, 0x4c69c0, 0x4c7030 | Per-frame remosaic crop flags for seamless switching. |
| `VendorCameraProperty::remosaicInitialFrameCount` | 0x4b4d00 | How many frames to skip before the first remosaic frame. |

`VendorCameraScenario::onCaptureFrame` (0x443680, 7,168 bytes) logs
`"onCapture Pure Raw Remosaic"` and drives this path. `VendorCaptureFrameSelector::
updateAndCheckSelectBayerComplete` (0x475410) waits for the Bayer frames to arrive.

### Software remosaic

The HAL also remosaics on the CPU/GPU side through a vendor library it loads at run
time. `SwRemosaicProcessorImpl::dlOpen` (0x3bbfd0) opens
`/vendor/lib64/libremosaic_wrapper.so` (or `/vendor/lib/…` on 32-bit processes) with
`dlopen`, then resolves seven symbols with `dlsym`:

```
remosaic_init  remosaic_deinit  remosaic_process
remosaic_process_param_set  remosaic_process_gain_set
remosaic_gainmap_gen  remosaic_debug
```

The same library is listed in `DT_NEEDED` as `libremosaic_wrapper.so` and
`libremosaiclib.so`.

| Function | Address | What it does |
|---|---|---|
| `SwRemosaicProcessorImpl::create` | 0x3bbdb0 | Loads the library and sets up the processor. |
| `SwRemosaicProcessorImpl::dlOpen` / `dlClose` | 0x3bbfd0 / 0x3bc3d0 | `dlopen`/`dlsym` and teardown. |
| `SwRemosaicProcessorImpl::ionOpen` / `ionAlloc` / `ionFree` / `ionClose` | 0x3bc270 – 0x3bc820 | ION buffers for the input and output images. |
| `SwRemosaicProcessorImpl::readEEPROM` | 0x3bc4f0 | Reads calibration data from the sensor EEPROM. |
| `SwRemosaicProcessorImpl::extControl` | 0x3bc910 | Passes an extension command to the vendor library. |
| `SwRemosaicProcessorImpl::process` | 0x3bce30 | Runs `remosaic_process` on two images. |
| `SwRemosaicProcessorImpl::processComplete` | 0x3bd350 | Handles the result. |
| `SwRemosaicController` | 0x4242c0 – 0x4252d0 | Owns the processor. `requestCapture` (0x424590) fills `SwRemosaicProcessor::OptionInfo` with the input images. |
| `SwRemosaicController::fillImageInfoForSwRemosaic` | 0x424750 | Builds the source and destination image info for the call. |
| `SwRemosaicController::onSwRemosaicComplete` | 0x4252d0 | Continues the scenario when the remosaic result is ready. |
| `SwRemosaicPostFrameHandler` and helper | 0x425c90 – 0x425ee0 | Routes the frame after the remosaic result. |
| `SwRemosaicPreFrameHandler` and helper | 0x425fe0 – 0x426550 | Prepares the input frame and its buffers before remosaic. |
| `TaaReprocessingHWPreFrameHandler::prepareBufferforSwRemosaic` | 0x426f70 | Prepares a reprocessing buffer for the same step. |

`SwRemosaicController::requestCaptureFromRefFrame` (0x424e70) takes a second frame
as the reference, which is the multi-frame remosaic path.

## Software binning

`SWBinning` is a plugin that bins the raw frame before remosaic. It is used to get a
smaller high-quality raw image from a high-resolution sensor.

| Function | Address | What it does |
|---|---|---|
| `SWBinning::requestProcess` / `processImpl` | 0x3b9490 / 0x3b9580 | Runs the binning plugin on a raw frame. |
| `SWBinning::createPreload` / `destroyPreload` | 0x3b9840 / 0x3b9930 | Loads and unloads the plugin. |
| `SWBinningController::requestProcess` | 0x412460 | Decides the source frame and calls the plugin. |
| `SWBinningController::onSWBinningComplete` | 0x412910 | Continues with the binned frame. |
| `VendorCameraScenario::onSWBinningComplete` | 0x455e00 | Scenario step after binning, 2,112 bytes. |
| `VendorCameraScenario::onPreparePureRawHighresFrameForSWBinning`, `onHandlePureRawHighresFrameToSWBinning` | 0x445280, 0x445300 | Pure-raw frame handling around the binning step. |
| `VendorCameraProperty::checkSWBinningAvailable`, `checkBinningMode`, `getBinningMode` | 0x4aef80, 0x4b1df0, 0x4b1cf0 | Feature flags and the mode. |
| `VendorFrame::setSWBinningFlag` / `getSWBinningFlag` | 0x4c6d80 / 0x4c6d90 | Per-frame flag. |

## Pure Bayer and pure raw

`CameraProperty::setUsePureBayer(bool)` (0x281410) stores one byte at offset 1100 and
logs the change at debug level. `getUsePureBayer` is at 0x284370. Log strings tied to
this mode are `"No use pure bayer!! frame(%d)"`, `"Only pure bayer is supported"` and
`"Only Pure Bayer mode is supported."`.

| Function | Address | What it does |
|---|---|---|
| `Frame::isRemosaicPureRawCapture` | 0x310e80 | True when the frame is a remosaic pure-raw capture: a byte flag at 0xfc70 is set, the frame group has a raw output buffer, and a raw-type field is 1. |
| `VendorFrame::setRemosaicPureRawBufCopy` / `needRemosaicPureRawBufCopy` | 0x4c7050 / 0x4c7060 | Requests a copy of the pure-raw buffer. |
| `Frame::useRemosaicBayer`, `setUseRemosaicBayer` | 0x30ea10, 0x30ea20 | Marks a remosaic Bayer frame. |
| `Frame::useAebBayer`, `setUseAebBayer` | 0x30ea30, 0x30ea40 | The same for AEB (multi-exposure) Bayer. |
| `Frame::usePreviewBayer`, `useCaptureBayer`, `getPreviewBayerSrcType` | 0x30e970, 0x30e9a0, 0x30e990 | Which source produced the Bayer image. |
| `Frame::getReprocessingBayerSrcType`, `setReprocessingBayerSrcType` | 0x30e9c0, 0x30e9e0 | Source of the reprocessing Bayer input. |
| `SocCameraProperty::supportDynamicBayer`, `useSingleBayerProcessing` | 0x3687d0, 0x3687e0 | Chooses between one and two Bayer processing paths. |

The log `"copy pure bayer to raw stream buffer!"` belongs to this group: the HAL
copies the pure Bayer buffer into the service raw buffer for a raw request. The test
helper `copyRemosaicPureRawFromInternalToServiceBufForTest` does the same for tests.

## Bayer crop and region of interest

Bayer crop values are kept on the `Frame` and consumed by the ISP and 3AA nodes:

| Function | Address | What it does |
|---|---|---|
| `Frame::setBayerCropRealRegion`, `getBayerCropRealRegion`, `isBayerCropRealRegionValid` | 0x30ed90, 0x30edc0, 0x30edb0 | The crop the sensor actually applied. |
| `Frame::setBayerCropRequestRegion`, `getBayerCropRequestRegion` | 0x30f0a0, 0x30f0c0 | The crop the request asked for. |
| `Frame::setBayerCropMinSize`, `getBayerCropMinSize` | 0x30ed30, 0x30ed50 | Minimum crop size. |
| `Frame::setBayerDownScalerSize`, `getBayerDownScalerSize` | 0x30f0f0, 0x30f110 | Down-scaler size for the Bayer path. |
| `Frame::setIspLeaderBayerCropRegion`, `getIspLeaderBayerCropRegion` | 0x30f180, 0x30f1c0 | Crop when the ISP leads the sensor. |
| `Frame::setEnableBayerCrop`, `getEnableBayerCrop` | 0x30f3d0, 0x30f3e0 | On/off switch. |
| `CameraProperty::setBayerCropLatest`, `getBayerCropLatest` | 0x280d50, 0x280de0 | Last crop per camera. |
| `SizePerFrameActivity::checkAndSetStatRoiRegion` | 0x2f20a0 | Derives the statistics ROI from `getBayerCropRealRegion`. |
| `SizePerFrameActivity::getPreviewMcscCropInBayerInputRegion` | 0x2eb5f0 | Crop inside the Bayer input for preview. |
| `SizePerFrameActivity::update` | 0x2f3130 | Size bookkeeping that includes the sensor crop. |
| `ImageSizeUtil::getStatsRoiRegion` | 0x3ef8d0 | ROI for 3A statistics. |

`VendorFrame::getRecoveryBayerCropRequestRegion` (0x4c69a0) keeps the requested crop
for recovery after a sensor mode switch.

## Metadata for raw

`VendorMetadataUtils::getRawSensorInfoFromBayerFormat` (0x4e84a0) turns a Bayer
format tag into a `RawSensorFormatInfo`. For the packed tags it sets a packed flag
at offset 12, stores bits per pixel at offset 8, and computes the stride with 7-bit
rounding.

`CameraProperty::getColorFilterArrangement` and
`VendorCameraProperty::getColorFilterArrangement` (0x4aae80) give the CFA pattern
for the `ANDROID_SENSOR_INFO_COLOR_FILTER_ARRANGEMENT` key.

`UniPluginUtil` converts between the HAL image type and the plugin buffer type for
raw data: `convertRawIn` and `convertRawOut` (0x3c1820). `PluginNode` and
`SecPluginLoader` call these on the plugin boundary.

`VendorCaptureFrameSelector` has `resetRawRequest` and raw selection helpers; it
decides which frame supplies the raw image when several frames are in flight.

## Keys that switch raw and remosaic on

Raw and remosaic are controlled in two places. The camera metadata carries the
request (section below). The pipeline itself uses a key-value store, `DataMap`. Its
keys are integers, and `SocDataMapKey::getName(int)` (0x369440, 24,208 bytes) holds
the integer to name table. `SocDataMapKey::getType(int)` gives the value type. A
reader calls `DataMap::isContained(int)` and then `DataMap::getData(int)`; it then
calls `Data::getBool()` or a similar getter.

| Key | Name | Written by | Read by |
|---|---|---|---|
| 10003 (0x2713) | `SENSOR_STREAM_DISABLE_BAYER_CROP` | `VendorCameraScenario::prepareSensorStreamConfig` (0x43ace0), `PhysicalPipelineFactory::generatePreviewInitializeInfo` (0x346300), `VendorCameraSecureScenario::startSensor` (0x46ef90) | `SensorStreamController::initialize` (0x364290) |
| 10004 (0x2714) | `SENSOR_STREAM_REMOSAIC_ENABLED` | `VendorCameraScenario::prepareSensorStreamConfig` (0x43ace0), `VendorCameraScenario::prepareFrameData` (0x43de50), `PhysicalPipelineFactory::generatePreviewInitializeInfo` (0x346300) | `ReprocessStreamController::create` (0x350c00), `ReprocessStreamController::initializeInternal` (0x3502d0), `SensorStreamController::initialize` (0x364290), `TaaReprocessingHWPreFrameHandlerHelper::prepareBuffer` (0x370140) |
| 10032 (0x2730) | `SENSOR_BAYER_PIXEL_FORMAT` | `VendorCameraScenario::prepareSensorStreamConfig`; the value comes from `VendorCameraProperty::getSensorExtendModeFormat` | `SensorStreamController::initialize` |
| 10033 (0x2731) | `SENSOR_BAYER_PIXEL_SIZE` | `VendorCameraScenario::prepareSensorStreamConfig` (two branches) | `SensorStreamController::initialize` |
| 10034 (0x2732) | `SENSOR_BAYER_COMPRESSION` | `VendorCameraScenario::prepareSensorStreamConfig`; the value comes from `VendorCameraProperty::getPixelCompressionInfo` | `SensorStreamController::initialize` |
| 10040 (0x2738) | `REPROCESS_STREAM_CAPTURE_FOR_RAW` | Not found in this library | `ReprocessStreamController::requestReprocessingCaptureFromBayerInternal` (0x3517a0), `ReprocessStreamController::requestReprocessingForTnrCapture` (0x356f60), `TaaReprocessingHWPreFrameHandlerHelper::initializePath` (0x370080), `…::prepareBuffer` (0x370140) |
| 10047 (0x273f) | `REPROCESS_STREAM_USE_PURE_BAYER` | `SsmActivity::requestNormalReprocess` / `requestSsmReprocess` (0x41df20 / 0x41e5a0), `VendorCameraScenario::checkTwiceReprocessing` (0x449130) | `ReprocessStreamController::requestBurstCaptureFromRefFrame` (0x354e60) |
| 10058 (0x274a) | `REPROCESS_STREAM_USE_INTERNAL_IMAGE_FOR_RAW` | Not found in this library | `TaaReprocessingHWPreFrameHandlerHelper::prepareBuffer` (0x370140) |
| 10059 (0x274b) | `REPROCESS_STREAM_USE_RAW_SOURCE_IMAGE` | Not found in this library | `TaaReprocessingHWPreFrameHandlerHelper::prepareBuffer` (0x370140) |

`VendorCameraScenario::prepareSensorStreamConfig` also fills the sensor stream keys
10001, 10002, 10005, 10006, 10007, 10016 to 10018, 10020, 10023, 10027, 10036 and
10037. `VendorCameraScenario::prepareFrameData` (0x43de50) fills the per-frame keys,
including 10004.

Keys 10038 to 10062 belong to the reprocessing stream. `ReprocessStreamController::create`
reads 10004 and 10050 (`REPROCESS_STREAM_SUPPORT_MULTI_FRAME`). `…::initializeInternal`
reads 10004, 10038, 10050 to 10052, 10054 to 10057, 10060 and 10063.

Two of these keys are confirmed twice. `SENSOR_STREAM_REMOSAIC_ENABLED` and
`REPROCESS_STREAM_SUPPORT_MULTI_FRAME` each appear in a log format string inside the
function that reads the key. The other names come from the order of the records in
`SocDataMapKey::getName`. That table also holds a second group of names for the same
numbers, for example `SSX_IN_LEADER` for 10001, so an integer alone does not always
name one key. The group depends on the caller.

## Camera metadata and vendor tags

The request still has to carry the raw request to the HAL. `Frame::getAndroidCameraMetadata`
returns the metadata of a frame. `MetadataConverter::convertDeviceToMetadata`
(0x2a27b0) builds metadata from the device nodes; `VendorCameraScenario::updateJpegMetadataForRawStream`
(0x445360) calls it for a raw still capture, with a `DeviceToMetadataConvertOptionInfo`.

`libsamsungcamerahalutils.so` has two helpers with `Raw` in the name:
`HalCameraMetadata::SetMetadataRaw(uint32_t, void const*, size_t)` and
`HalCameraMetadata::GetRawCameraMetadata()`. Here `raw` means the serialized
metadata buffer, not Bayer data. They copy the whole buffer and do not name one tag.

Vendor tags: these binaries register five vendor tag sections:
`com.samsung.pixel.experimental2016`, `com.samsung.pixel.experimental2017`,
`com.samsung.pixel.experimental2019`, `com.samsung.internal` and
`com.samsung.hal.logicalcamera`. No vendor tag name in the seven libraries contains
`RAW`, `BAYER` or `REMOSAIC`. So this HAL does not expose a named vendor tag for raw
or remosaic capture. It uses the `DataMap` keys above instead.

`CameraManager::getMetadataVendorTagOps` (0x2752e0) posts a task to the camera thread
and returns the vendor tag operations of the device. `Camera::getMetadataVendorTagOps`
(0x26fef0) is a 16-byte stub that only returns.

## PAF (phase-detect autofocus) resources

PAF uses extra video nodes next to the Bayer node, and the HAL allocates them:

| Function | Address | What it does |
|---|---|---|
| `PafResourceManager::allocate` | 0x20b3a0 | Allocates a PAF resource set (2,768 bytes). |
| `PafResourceManager::allocateAeb` | 0x20b1c0 | The AEB variant. |
| `PafResourceManager::acquire3aaPath`, `release3aaPath` | 0x20c290, 0x20c1c0 | Takes or frees the 3AA path that carries PAF data. |
| `PafResourceManager::updateSensorIdInfoForPaf`, `…PafAeb`, `…ForLme` | 0x20c510, 0x20c660, 0x20c7c0 | Maps sensor IDs to PAF and LME nodes. |
| `PafResourceFactory::getPafVidList`, `getAebPafVidList`, `getPafNodeList` | 0x25d940, 0x25d950, 0x25d900 | The node tables. |
| `CameraSensorNodeFactory::bayerVid` / `bayerAebVid` | 0x257020 / 0x257160 | Bayer node numbers used when building these tables. |

## Remosaic and binning size checks

`DeviceNodeStreamMetaUtil::captureSizeChecker` (0x221240) logs
`"Size error : vid(%d) Bayer input (%dx%d) != RAW output (%dx%d)"`,
`"Size error : vid(%d) RAW input (%dx%d) != RAW output (%dx%d)"` and
`"Size error : vid(%d) RAW size (%dx%d) != Sensor size (%dx%d)"`. These are the
three comparisons the HAL makes on a raw pipeline before it starts.

## Getting the data off the device

This page describes the paths inside the code. To collect raw frames from a phone,
see [Getting raw (Bayer) files off the phone](12-get-raw-on-device.md). It gives the
DNG path, the HAL image dump properties, and a small V4L2 tool (`tools/bayer_cap.c`).

## Limits of this page

- No code was run. Every statement comes from symbols, literals and the instruction
  stream.
- Calls through the remosaic library and through vtables cannot be followed. The
  seven `dlsym` names are exact; what each one does inside
  `libremosaic_wrapper.so` is unknown, because that library is not in this folder.
- The enum values of `ColorFormat::RawType` are only known for 2 and 3 (comparisons
  in `sendRawResultWithoutReprocessing`). The rest is unknown.
- The `o…` and `AG12` tags are handled like the `p…` tags in the same switch, but the
  name suggests a Samsung extension, not a standard V4L2 format.
- `PAF` is expanded as phase-detect autofocus from the function names only. No
  string in the binary spells it out.
- The `DataMap` key numbers come from a `mov` of the key value just before a
  `DataMap` call. A write was counted only when the function builds the value with
  `SocDataMapKey::getType`. A key that the caller fills outside this library shows
  "not found".
