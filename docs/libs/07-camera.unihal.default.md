# camera.unihal.default.so

Placeholder module. Contains no camera code.

## File facts

| Item | Value |
|---|---|
| Stage | Optional wrapper for unihal_entry.so |
| File size | 10.2 KB |
| Code (`.text`) | 36 B |
| Functions found | 1 |
| Exported functions (`dynsym`) | 0 |
| Imported symbols | 1 |
| Build ID | `5c468af9385562be6f7deb1d24864ac3` |
| Android API | 33 |
| SONAME | `camera.unihal.default.so` |

Dependencies (`DT_NEEDED`): `unihal_entry.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`

## What it does

The library is 10 KB and its `.text` section is 36 bytes. Those bytes are:

```
1000: adrp x0, 0x2000      // address of a page descriptor
1004: add  x0, x0, #0
1008: b    0x1050          // __cxa_finalize, the finalizer trampoline
100c: udf  #0
1010: ret
1020: b    0x1010
```

It exports no functions in `.dynsym` and defines no `.rodata`. Its only content
besides the stub is ELF metadata: `.dynsym`, `.rela.plt` with the
`__cxa_finalize` entries, `.eh_frame` and `.eh_frame_hdr`.

`DT_NEEDED` lists `unihal_entry.so`, `libc++.so`, `libc.so`, `libm.so`, `libdl.so`.

## Conclusion

This file is a loadable placeholder. All camera paths go to `unihal_entry.so`, which
is not in this folder. The version tag to check is `camera.unihal.default`: if the
device uses the UniHAL entry, the real implementation is in that other library.

## What can be done with it

- Verify the loader: `dlopen` succeeds and resolves to `unihal_entry.so`.
- Nothing else: there is no code to call, no symbol to hook, no string to search.

## Key functions

| Address | Size | Function | What it does |
|---|---|---|---|
| `0x1000` | 36 | `.text` | Only code body: a jump to the __cxa_finalize PLT entry, then a returner. |

## Code layout by module

1 module visible. The largest:

| Module | Functions | Bytes |
|---|---|---|
| `C/other` | 1 | 36 |

Function categories: logic 1.

## Full function list

All 1 functions, with address, size, category and the resolved description: [../catalogue/camera.unihal.default.md](../catalogue/camera.unihal.default.md). The raw machine listing is [../../analysis/disasm/camera.unihal.default.s](../../analysis/disasm/camera.unihal.default.s).

## Analysis notes and limits

- Nothing to analyse: one stub. The interesting library is `unihal_entry.so`,
  which is not present.
