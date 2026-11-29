#!/usr/bin/env python3
"""Rebuild the bundled glyph masks (Pillow and the listed system fonts)."""

import struct
from pathlib import Path
from collections import deque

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
    "truetype/liberation/LiberationMono-Bold.ttf",
)
SUIT_FONTS = (
    "truetype/dejavu/DejaVuSans.ttf",
    "truetype/dejavu/DejaVuSans-Bold.ttf",
    "truetype/dejavu/DejaVuSerif.ttf",
    "truetype/dejavu/DejaVuSerif-Bold.ttf",
    "truetype/noto/NotoSansSymbols2-Regular.ttf",
    "truetype/noto/NotoSansSymbols-Regular.ttf",
)


def render(font_path, glyph, stroke=0):
    image = Image.new("L", (256, 160))
    font = ImageFont.truetype(str(FONT_ROOT / font_path), 104)
    ImageDraw.Draw(image).text((15, 0), glyph, font=font, fill=255, stroke_width=stroke)
    return image.crop(image.getbbox())


def mask(image):
    image = image.crop(image.getbbox())
    aspect = image.width / image.height
    image = image.resize((WIDTH, HEIGHT), Image.Resampling.BOX)
    rows = [
        sum((image.getpixel((x, y)) >= 120) << x for x in range(WIDTH))
        for y in range(HEIGHT)
    ]
    return struct.pack(">f32I", aspect, *rows)


def main_ink(image):
    """Keep the main silhouette when a printed pip's stem is detached."""
    remaining = {(x, y) for y in range(image.height) for x in range(image.width)
                 if image.getpixel((x, y)) >= 100}
    largest = []
    while remaining:
        seed = remaining.pop()
        component = []
        pending = deque([seed])
        while pending:
            x, y = pending.popleft()
            component.append((x, y))
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    other = x + dx, y + dy
                    if other in remaining:
                        remaining.remove(other)
                        pending.append(other)
        if len(component) > len(largest):
            largest = component
    result = Image.new("L", image.size)
    for point in largest:
        result.putpixel(point, 255)
    return result


def pip_variants(suit):
    if suit == 1:
        for inset in (0, 6, 12):
            image = Image.new("L", (101, 101))
            ImageDraw.Draw(image).polygon(((50, 0), (74 - inset, 26 + inset), (100, 50),
                                           (74 - inset, 74 - inset), (50, 100),
                                           (26 + inset, 74 - inset), (0, 50), (26 + inset, 26 + inset)),
                                          fill=255)
            yield image
    if suit == 3:
        for spread in (0, 6):
            image = Image.new("L", (101, 106))
            draw = ImageDraw.Draw(image)
            draw.ellipse((0, 29, 56, 88 + spread), fill=255)
            draw.ellipse((44, 29, 100, 88 + spread), fill=255)
            draw.polygon(((50, 0), (96, 50), (50, 75), (4, 50)), fill=255)
            yield image.copy()
            draw.polygon(((50, 61), (68, 105), (32, 105)), fill=255)
            yield image


def main():
    templates = set()
    for rank, glyphs in enumerate(RANKS):
        for glyph in ("10", "T") if rank == 3 else glyphs:
            for font in RANK_FONTS:
                for stroke in (0, 2):
                    templates.add(bytes([rank]) + mask(render(font, glyph, stroke)))
    for suit, glyph in enumerate(SUITS):
        for font in SUIT_FONTS:
            glyph_image = render(font, glyph)
            shape = mask(glyph_image)
            if shape != mask(render(font, "\U0010ffff")):
                templates.add(bytes([8 + suit]) + shape)
                if suit in (0, 3):
                    templates.add(bytes([8 + suit]) + mask(main_ink(glyph_image)))
                    if font in SUIT_FONTS[:2]:
                        for height in (11, 15, 20, 28):
                            width = round(height * glyph_image.width / glyph_image.height)
                            small = glyph_image.resize((width, height), Image.Resampling.LANCZOS)
                            for threshold in (100, 155):
                                solid = small.point(lambda value: 255 if value >= threshold else 0)
                                templates.add(bytes([8 + suit]) + mask(main_ink(solid)))
        for image in pip_variants(suit):
            templates.add(bytes([8 + suit]) + mask(image))
    for aspect in (.72, .87, 1.05):
        for stroke in (7, 10, 14):
            image = Image.new("L", (round(100 * aspect), 100))
            draw = ImageDraw.Draw(image)
            draw.rectangle((0, 0, stroke - 1, 99), fill=255)
            draw.rounded_rectangle((stroke + 9, 0, image.width - 1, 99),
                                   radius=17, outline=255, width=stroke)
            templates.add(bytes([3]) + mask(image))
    # These printed shapes are valid lookalikes, but never complete coinche ranks.
    for label, glyph in enumerate("0123456", start=12):
        for font in RANK_FONTS:
            templates.add(bytes([label]) + mask(render(font, glyph)))
    destination = Path(__file__).resolve().parents[1] / "app/src/main/assets/glyphs.bin"
    destination.write_bytes(b"".join(sorted(templates)))


if __name__ == "__main__":
    main()
