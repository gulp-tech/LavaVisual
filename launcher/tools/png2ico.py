#!/usr/bin/env python3
"""PNG -> ICO with the PNG stored verbatim (supported since Windows Vista).

Usage: png2ico.py input.png output.ico
"""
import struct
import sys


def main() -> None:
    src, dst = sys.argv[1], sys.argv[2]
    png = open(src, "rb").read()
    if png[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit(f"{src}: not a PNG file")
    width, height = struct.unpack(">II", png[16:24])
    header = struct.pack("<HHH", 0, 1, 1)  # reserved, type=icon, count=1
    entry = struct.pack(
        "<BBBBHHII",
        0 if width >= 256 else width,
        0 if height >= 256 else height,
        0,  # palette colors
        0,  # reserved
        1,  # colour planes
        32,  # bits per pixel
        len(png),
        len(header) + 16,  # offset of the image data
    )
    open(dst, "wb").write(header + entry + png)
    print(f"{src} ({width}x{height}) -> {dst} ({len(png) + 22} bytes)")


if __name__ == "__main__":
    main()
