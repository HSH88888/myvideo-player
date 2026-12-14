#!/usr/bin/env python3
"""MyVideo 앱 아이콘 — 검정 바탕 + 시안 테두리 + 앰버 재생 삼각형 + 아래 두 줄 바.

MDIR 도스 감성(모노·각진 상자)을 그대로 이어받되, 색만 동영상 앱(검정 + 시안/앰버)으로 바꿨다.
"""
import os
from PIL import Image, ImageDraw

OUT = os.path.join(os.path.dirname(__file__), "..", "app", "res")
SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}

BG = (10, 12, 16)
CYAN = (0, 229, 255)
AMBER = (255, 213, 79)
TEAL = (0, 122, 138)


def draw(size):
    s = 8  # 슈퍼샘플링
    n = size * s
    im = Image.new("RGB", (n, n), BG)
    d = ImageDraw.Draw(im)

    # 바깥 테두리 — 도스 창
    d.rectangle([0, 0, n - 1, n - 1], outline=CYAN, width=max(2, n // 40))

    # 재생 삼각형 (앰버) — 가운데보다 살짝 위
    cx, cy = n * 0.52, n * 0.44
    r = n * 0.24
    d.polygon([(cx - r * 0.75, cy - r), (cx - r * 0.75, cy + r), (cx + r, cy)], fill=AMBER)
    # 삼각형 테두리
    d.line([(cx - r * 0.75, cy - r), (cx - r * 0.75, cy + r), (cx + r, cy), (cx - r * 0.75, cy - r)],
           fill=BG, width=max(2, n // 90))

    # 아래 두 줄 제어 바 (시안) — 1줄은 길게, 2줄은 일곱 칸
    y1 = n * 0.72
    d.rectangle([n * 0.10, y1, n * 0.90, y1 + n * 0.06], outline=CYAN, width=max(2, n // 90))
    y2 = n * 0.82
    x = n * 0.10
    each = (n * 0.80 - 6 * n * 0.012) / 7
    for i in range(7):
        col = TEAL if i in (2, 3) else BG
        d.rectangle([x, y2, x + each, y2 + n * 0.06], fill=col, outline=CYAN, width=max(1, n // 140))
        x += each + n * 0.012

    return im.resize((size, size), Image.LANCZOS)


def main():
    for dens, px in SIZES.items():
        folder = os.path.join(OUT, "mipmap-" + dens)
        os.makedirs(folder, exist_ok=True)
        draw(px).save(os.path.join(folder, "ic_launcher.png"))
        print("wrote", folder)


if __name__ == "__main__":
    main()
