#!/usr/bin/env python3
"""Patch camera.s5e8835.so so the HAL image dump is always allowed.

The dump is gated by ProductProperty::debugEnabled(bool) at 0x1e9520. On a retail
build it returns false, so DebugDumpHelper::isEnabled and DumpProperty::isEnable
return false before they read the dump properties.

The patch replaces the first 8 bytes of that function with:

    mov w0, #1
    ret

so the gate always passes. The file offset equals the virtual address in this
library (the .text segment starts at 0x1b1000 in both).

Usage:
    python3 patch-hal-dump.py <in.so> <out.so>
"""
import sys

OFFSET = 0x1E9520
PATCH = bytes.fromhex("20008052c0035fd6")  # mov w0, #1 ; ret


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    src, dst = sys.argv[1], sys.argv[2]
    data = bytearray(open(src, "rb").read())
    if len(data) < OFFSET + 8:
        print("file is too small")
        return 1
    old = bytes(data[OFFSET:OFFSET + 8])
    if old == PATCH:
        print("already patched")
    else:
        print("old bytes:", old.hex())
        data[OFFSET:OFFSET + 8] = PATCH
        open(dst, "wb").write(data)
        print("patched ->", dst)
    return 0


if __name__ == "__main__":
    sys.exit(main())
