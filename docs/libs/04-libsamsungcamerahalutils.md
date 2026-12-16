# libsamsungcamerahalutils.so

Metadata and vendor-tag utilities: `HalCameraMetadata` and `VendorTagManager`.

## File facts

| Item | Value |
|---|---|
| Stage | Shared utility library (used by the AIDL layer and the HWL layer) |
| File size | 55.9 KB |
| Code (`.text`) | 27.4 KB |
| Functions found | 58 |
| Exported functions (`dynsym`) | 57 |
| Imported symbols | 47 |
| Build ID | `3f63e3da13a42a6ef38341dd0ccda9af` |
| Android API | 33 |
| SONAME | `libsamsungcamerahalutils.so` |

Dependencies (`DT_NEEDED`): `lib_profiler.so`, `libcamera_metadata.so`, `libcutils.so`, `libgrallocusage.so`, `libhardware.so`, `liblog.so`, `libutils.so`, `libui.so`, `libsync.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

This library holds two classes and their hash-table instantiations.

## HalCameraMetadata

A reference-counted C++ wrapper around the C struct `camera_metadata_t`. It adds a
mutex and type checking to the C API in `libcamera_metadata.so`.

| Function group | Behaviour |
|---|---|
| `Create(camera_metadata*)` (0x5030) | Takes ownership: allocates a 56-byte object, sets its vtable, zeroes the state, stores the `camera_metadata_t*` at offset 0x30, and logs `"%s: metadata cannot be nullptr."` on a null argument. |
| `Create(width, height)` (0x50b0) | Calls `allocate_camera_metadata`, then wraps the result. |
| `Clone(camera_metadata const*)` (0x5140) | `clone_camera_metadata`, then wrap. |
| `Set(tag, data, count)` (0x5770 – 0x5d70) | Seven typed overloads (byte, int32, float, int64, double, rational, string). Each checks `IsTypeValid`, resizes when needed, then calls `update_camera_metadata_entry`. |
| `Get(tag, camera_metadata_ro_entry*)` (0x5fa0) | `find_camera_metadata_entry`, with the mutex held. |
| `Erase` (0x6120, 0x6650) | Deletes one tag or a set of tags with `delete_camera_metadata_entry`. |
| `Append` (0x6ee0, 0x6f70) | Merges another metadata object with `append_camera_metadata`. |
| `ResizeIfNeeded` (0x5440) | Reallocates the buffer when `calculate_camera_metadata_entry_data_size` needs more room. |
| `Dump` (0x6bf0) | Prints entries to a file descriptor with a verbosity level. |
| `PrintData` (0x6760) | Formats one value array for `Dump`. |

The object layout, from the loads and stores: vtable at 0x00, the mutex at 0x08,
the `camera_metadata_t*` at 0x30. The destructor (0x52a0) locks the mutex and
calls `free_camera_metadata`.

`Get` (0x5fa0) shows the locking rule: `lock`, `find_camera_metadata_ro_entry`,
`unlock`. A null output pointer logs and returns -22 (`-EINVAL`).

## VendorTagManager

A singleton (0x7ee0) that turns Samsung vendor tags into IDs usable in camera
metadata. It keeps three maps:

- `(section, tag name) -> VendorTagInfo` (string pair hash, 0xb3b0),
- `tag id -> VendorTagInfo` (0xae00),
- `unsigned int -> tag name` (0xa050).

`AddTags` (0x80a0) appends sections and allocates IDs. `GetTag`
(0x9090) resolves a name, and `GetTagName`/`GetSectionName`/`GetTagType`/`GetTagInfo`
(0x8ae0 – 0x8ef0) look an ID up and log
`"%s Unknown vendor tag ID: 0x%x (%u)"` when it is unknown. `Reset` (0x8840)
clears everything.

The library has 58 code bodies and 1,801 bytes of `.rodata`; the strings are log
formats and tag section names.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x5030` | 128 | `android::samsung_camera_hal::HalCameraMetadata::Create(camera_metadata*)` | Wrap an existing camera_metadata_t; logs when the pointer is null. |
| `0x50b0` | 144 | `android::samsung_camera_hal::HalCameraMetadata::Create(unsigned long, unsigned long)` | Allocate a new camera metadata buffer and wrap it. |
| `0x5140` | 160 | `android::samsung_camera_hal::HalCameraMetadata::Clone(camera_metadata const*)` | Clone arbitrary camera metadata. |
| `0x5440` | 240 | `android::samsung_camera_hal::HalCameraMetadata::ResizeIfNeeded(unsigned long, unsigned long)` | Grow the metadata buffer if the entry does not fit. |
| `0x5770` | 256 | `android::samsung_camera_hal::HalCameraMetadata::Set(unsigned int, unsigned char const*, unsigned int)` | Typed Set() for byte arrays. |
| `0x5fa0` | 160 | `android::samsung_camera_hal::HalCameraMetadata::Get(unsigned int, camera_metadata_ro_entry*) const` | Get() with mutex protection, returns a read-only entry. |
| `0x6120` | 1072 | `android::samsung_camera_hal::HalCameraMetadata::Erase(std::__1::unordered_set<unsigned int, std::__1::hash<un…` | Erase a set of tags in one pass. |
| `0x6bf0` | 752 | `android::samsung_camera_hal::HalCameraMetadata::Dump(int, android::samsung_camera_hal::MetadataDumpVerbosity,…` | Dump all entries to a file descriptor. |
| `0x7ee0` | 448 | `android::samsung_camera_hal::VendorTagManager::GetInstance()` | VendorTagManager singleton accessor. |
| `0x80a0` | 1936 | `android::samsung_camera_hal::VendorTagManager::AddTags(std::__1::vector<android::samsung_camera_hal::VendorTa…` | AddTags: register vendor tag sections and allocate IDs. |
| `0x8c40` | 352 | `android::samsung_camera_hal::VendorTagManager::GetTagName(unsigned int) const` | GetTagName: ID to 'section.tag' string, logs unknown IDs. |

## Code layout by module

3 modules visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `android::samsung_camera_hal` | 44 | 16640 |
| `std/CRT` | 13 | 11184 |
| `void std::__1` | 1 | 272 |

Function categories: metadata 26, logic 18, logic+log 9, veneer 3, destructor 2.

## Full function list

All 58 functions, with address, size, category and the resolved description: [../catalogue/libsamsungcamerahalutils.md](../catalogue/libsamsungcamerahalutils.md). The raw machine listing is [../../analysis/disasm/libsamsungcamerahalutils.s](../../analysis/disasm/libsamsungcamerahalutils.s).

## Analysis notes and limits

- `HalCameraMetadata` users in other libraries pass the object by
  `std::unique_ptr`, so ownership rules are visible from the signatures.
- The vendor tag tables themselves are not in this library: the strings are built
  from the tag sections that callers add at run time.
