"""Generate lit, shadowed and partially covered corners for the JVM smoke test."""

import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

output = Path(sys.argv[1])
font_dir = Path("/usr/share/fonts")
faces = [
    ("truetype/dejavu/DejaVuSans.ttf", ("7", "8", "9", "10", "V", "D", "R", "A")),
    ("truetype/liberation/LiberationMono-Bold.ttf", ("7", "8", "9", "10", "J", "Q", "K", "A")),
]
suit_font = ImageFont.truetype(str(font_dir / "truetype/dejavu/DejaVuSans.ttf"), 102)


def put(image, value, font, center, top, color):
    glyph = Image.new("L", (250, 170))
    ImageDraw.Draw(glyph).text((10, 0), value, fill=255, font=font)
    glyph = glyph.crop(glyph.getbbox())
    image.paste(color, (center - glyph.width // 2, top), glyph)


for variant, (face, ranks) in enumerate(faces):
    rank_font = ImageFont.truetype(str(font_dir / face), 123)
    for suit, symbol in enumerate("♣♦♥♠"):
        for rank, label in enumerate(ranks):
            image = Image.new("RGB", (288, 336), "#fbf8ed" if not variant else "#c9c4b5")
            reddish = suit in (1, 2)
            color = "#a1172e" if reddish else "#141c20"
            put(image, label, rank_font, 146 - variant * 12, 55 + variant * 8, color)
            put(image, symbol, suit_font, 146 - variant * 12, 181 + variant * 5, color)
            image = image.resize((96, 112), Image.Resampling.LANCZOS)
            if variant:
                image = image.filter(ImageFilter.GaussianBlur(.6))
            image.save(output / f"{suit * 8 + rank}-{variant}.png")

Image.new("RGB", (96, 112), "#fbf8ed").save(output / "-1-empty.png")
image = Image.open(output / "19-0.png")
ImageDraw.Draw(image).rectangle((0, 55, 95, 111), fill="#fffdfa")
image.save(output / "-1-covered.png")
