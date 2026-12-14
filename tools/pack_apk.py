#!/usr/bin/env python3
"""aapt2 가 만든 기본 APK 에 classes.dex 와 Rust 라이브러리를 넣는다.

사용법: pack_apk.py <base.apk> <classes.dex> <libmyvideo.so> <out.apk>

`resources.arsc` 는 반드시 ZIP_STORED 로 넣는다 — 압축하면 targetSdk 30+ 기기에서
설치가 거부된다(MDIR v1.0.0 에서 겪은 문제).
"""
import sys
import zipfile

def main():
    if len(sys.argv) != 5:
        print("사용법: pack_apk.py <base.apk> <classes.dex> <lib.so> <out.apk>")
        return 2
    base, dex, so, out = sys.argv[1:]

    src = zipfile.ZipFile(base)
    dst = zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED)
    for info in src.infolist():
        data = src.read(info.filename)
        zi = zipfile.ZipInfo(info.filename, date_time=(2026, 12, 15, 0, 0, 0))
        zi.compress_type = (
            zipfile.ZIP_STORED if info.filename == "resources.arsc" else zipfile.ZIP_DEFLATED
        )
        dst.writestr(zi, data)
    src.close()

    zi = zipfile.ZipInfo("classes.dex", date_time=(2026, 12, 15, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_DEFLATED
    with open(dex, "rb") as f:
        dst.writestr(zi, f.read())

    zi = zipfile.ZipInfo("lib/arm64-v8a/libmyvideo.so", date_time=(2026, 12, 15, 0, 0, 0))
    zi.compress_type = zipfile.ZIP_DEFLATED
    with open(so, "rb") as f:
        dst.writestr(zi, f.read())

    dst.close()
    print("packed", out, "from", base)
    return 0

if __name__ == "__main__":
    sys.exit(main())
