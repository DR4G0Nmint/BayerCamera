# libexynos_sensor_interface.so

Sensor interface helper: lock-free ring buffer, mmap device, sysfs nodes, sensor manager.

## File facts

| Item | Value |
|---|---|
| Stage | Kernel interface helper (sensor events) |
| File size | 131.7 KB |
| Code (`.text`) | 26.4 KB |
| Functions found | 80 |
| Exported functions (`dynsym`) | 79 |
| Imported symbols | 49 |
| Build ID | `6cb85c106f90ca82515e8aebfd07e088` |
| Android API | 34 |
| SONAME | `libexynos_sensor_interface.so` |

Dependencies (`DT_NEEDED`): `liblog.so`, `libsensorndkbridge.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

The library belongs to
`android::vendor::samsung::exynos::sensor` and gives the camera HAL a way to read
sensor events without blocking. It depends on `libsensorndkbridge.so`, so the event
source is the Android sensor NDK bridge.

## LockFreeRingBufferReader / Writer

A single-producer, single-consumer ring over a `LockFreeRingBuffer` control block.
`Init` (0x10050 reader, 0x10af0 writer) takes the buffer and its length.
`Read` (0x10220, 992 bytes) and `ReadTail` (0x108c0) copy out the oldest data and
check the canary; the log strings in those functions are
`"it will be read from oldest data. (r:..."`, `"canary of ring buffer are broken"`
and `"ring buffer reader is not initialized"`. `Write` (0x10c80) appends data,
`lap_count`, `last_write`, `valid_to` and `max_len` expose the writer state. All
accounting is done with atomics (`ldaxr`/`stlxr` on the ARMv8 side), which is why
there are no locks in this code.

## MmapDevice

Owns an open file descriptor and one mapping for a sensor device node.
`Open` (0x11250) checks `isOpen`, calls `open` (`__open_2`), logs
`"failed to open %s. (errno:%d, msg:%s)"`. `Mmap` (0x113a0) first opens the
node when the stored descriptor is negative, then maps it with `mmap` and logs
`"mmap <address: %p, size: %lu>"`. `Munmap` (0x11310) and `Close` (0x11140)
undo the work and guard against double close.

## SysfsNode

`GetValue(unsigned long&)` (0x11520) opens the node, reads with `fscanf("%lu")`
and logs `"sysfs get <path : %s, value : %lu>"`.

## SensorManager

`SensorManager(vector<string> const&)` (0x115f0) keeps a set of sensor names.
`Enable`/`Disable` (0x11830 – 0x11a00) write to sysfs and log `"failed to enable
%s"`. `Read`/`ReadTail` (0x11a70 – 0x11d10) pull a named sensor's events via the
ring buffer, and `GetSensorStatus` (0x11dc0, 0x11e70) reports the state map.

The remaining functions are libc++ hash-table and vector code for the maps that
hold the sensor names.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x10220` | 992 | `android::vendor::samsung::exynos::sensor::LockFreeRingBufferReader::Read(unsigned char*, unsigned int)` | Reader Read: copy the oldest N bytes out of the ring, verify the canary. |
| `0x108c0` | 512 | `android::vendor::samsung::exynos::sensor::LockFreeRingBufferReader::ReadTail(unsigned char*, unsigned int)` | ReadTail: read only data written since the last read. |
| `0x10c80` | 288 | `android::vendor::samsung::exynos::sensor::LockFreeRingBufferWriter::Write(unsigned char const*, unsigned int)` | Writer Write: append with wrap-around and lap counter update. |
| `0x113a0` | 320 | `android::vendor::samsung::exynos::sensor::MmapDevice::Mmap(unsigned long)` | Mmap: map a sensor device node, log the address and size. |
| `0x11520` | 208 | `android::vendor::samsung::exynos::sensor::SysfsNode::GetValue(unsigned long&)` | SysfsNode::GetValue: read one unsigned long from sysfs. |
| `0x11a70` | 336 | `android::vendor::samsung::exynos::sensor::SensorManager::Read(std::__1::unordered_map<std::__1::basic_string<…` | SensorManager::Read for a set of sensor names. |

## Code layout by module

3 modules visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `android::vendor` | 65 | 13072 |
| `std/CRT` | 14 | 13524 |
| `void std::__1` | 1 | 432 |

Function categories: logic+log 29, logic 19, log-only 13, destructor 9, veneer 8, constructor 2.

## Full function list

All 80 functions, with address, size, category and the resolved description: [../catalogue/libexynos_sensor_interface.md](../catalogue/libexynos_sensor_interface.md). The raw machine listing is [../../analysis/disasm/libexynos_sensor_interface.s](../../analysis/disasm/libexynos_sensor_interface.s).

## Analysis notes and limits

- The control block layout is only visible through the offsets used in
  `Init`/`Read`/`Write`; the header is not in the tree. Offsets are consistent
  between reader and writer.
- The dynamic symbol table has 140 function symbols at 79 distinct addresses.
  80 code bodies are documented, which is all code in `.text`.
