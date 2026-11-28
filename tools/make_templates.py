#!/usr/bin/env python3
"""Rebuild the bundled glyph masks (Pillow and the listed system fonts)."""

import struct
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

WIDTH, HEIGHT = 24, 32
RANKS = ("7", "8", "9", "10T", "VJ", "DQ", "RK", "A")
SUITS = "♣♦♥♠"
FONT_ROOT = Path("/usr/share/fonts")
RANK_FONTS = (
    "truetype/dejavu/DejaVuSans.ttf",
    "truetype/dejavu/DejaVuSansCondensed-Bold.ttf",
    "truetype/dejavu/DejaVuSerif.ttf",
    "truetype/dejavu/DejaVuSerifCondensed-Bold.ttf",
    "truetype/liberation2/LiberationSans-Regular.ttf",
    "truetype/liberation2/LiberationSans-Bold.ttf",
    "truetype/liberation2/LiberationSerif-Regular.ttf",
    "truetype/liberation2/LiberationSerif-Bold.ttf",
    "opentype/urw-base35/URWBookman-Demi.otf",
    "opentype/urw-base35/NimbusRoman-Bold.otf",
    "opentype/urw-base35/NimbusSansNarrow-Bold.otf",
    "opentype/urw-base35/NimbusSans-Regular.otf",
    "opentype/urw-base35/C059-Bold.otf",
)
SUIT_FONTS = (
    "truetype/dejavu/DejaVuSans.ttf",
    "truetype/dejavu/DejaVuSans-Bold.ttf",
    "truetype/dejavu/DejaVuSerif.ttf",
    "truetype/dejavu/DejaVuSerif-Bold.ttf",
    "truetype/noto/NotoSansSymbols2-Regular.ttf",
    "truetype/noto/NotoSansSymbols-Regular.ttf",
)


def mask(font_path, glyph, stroke=0):
    image = Image.new("L", (256, 160))
    font = ImageFont.truetype(str(FONT_ROOT / font_path), 104)
    ImageDraw.Draw(image).text((15, 0), glyph, font=font, fill=255, stroke_width=stroke)
    image = image.crop(image.getbbox())
    aspect = image.width / image.height
    image = image.resize((WIDTH, HEIGHT), Image.Resampling.BOX)
    rows = [
        sum((image.getpixel((x, y)) >= 120) << x for x in range(WIDTH))
        for y in range(HEIGHT)
    ]
    return struct.pack(">f32I", aspect, *rows)


def main():
    templates = set()
    for rank, glyphs in enumerate(RANKS):
        for glyph in ("10", "T") if rank == 3 else glyphs:
            for font in RANK_FONTS:
                for stroke in (0, 2):
                    templates.add(bytes([rank]) + mask(font, glyph, stroke))
    for suit, glyph in enumerate(SUITS):
        for font in SUIT_FONTS:
            shape = mask(font, glyph)
            if shape != mask(font, "\U0010ffff"):
                templates.add(bytes([8 + suit]) + shape)
    destination = Path(__file__).resolve().parents[1] / "app/src/main/assets/glyphs.bin"
    destination.write_bytes(b"".join(sorted(templates)))


if __name__ == "__main__":
    main()
