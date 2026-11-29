"""Render camera-sized scenes with four-index cards, shadows and occlusion."""

import math
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageEnhance, ImageFilter, ImageFont

OUTPUT = Path(sys.argv[1])
WIDTH, HEIGHT = 760, 560
CARD_WIDTH, CARD_HEIGHT = 208, 304
RANKS = ("7", "8", "9", "10", "J", "Q", "K", "A")
SUITS = "♣♦♥♠"
FONTS = Path("/usr/share/fonts")
SYMBOLS = FONTS / "truetype/dejavu/DejaVuSans.ttf"
FACES = (
    FONTS / "opentype/urw-base35/NimbusRoman-Bold.otf",
    FONTS / "truetype/liberation/LiberationMono-Bold.ttf",
)
REFERENCE_X = 22
REFERENCE_Y = 31


def put(image, text, font_path, size, x, y, color):
    font = ImageFont.truetype(str(font_path), size)
    left, top, right, _ = font.getbbox(text)
    ImageDraw.Draw(image).text((x - (right + left) / 2, y - top), text, font=font, fill=color)


def card_face(card, style):
    suit, rank = divmod(card, 8)
    color = "#a12031" if suit in (1, 2) else "#1d1d21"
    face = Image.new("RGBA", (CARD_WIDTH, CARD_HEIGHT))
    draw = ImageDraw.Draw(face)
    draw.rounded_rectangle((0, 0, CARD_WIDTH - 1, CARD_HEIGHT - 1), radius=11,
                           fill="#efecdf" if style == 0 else "#dbd7ce", outline="#b9b6ae")
    for x in (REFERENCE_X, CARD_WIDTH - REFERENCE_X):
        patch = Image.new("RGBA", (48, 65))
        rank_size = 27 if rank == 3 else 31
        glyph = RANKS[rank]
        if style == 0 and 4 <= rank <= 6:
            glyph = ("V", "D", "R")[rank - 4]
        if style >= 2 and rank in (3, 4):
            # This four-index deck uses a narrow 1 and enclosed 0, and a hooked J.
            index = ImageDraw.Draw(patch)
            if rank == 3:
                if style == 2:
                    index.line((16, 10, 16, 34), fill=color, width=3)
                index.rounded_rectangle((22, 10, 34, 34), radius=6, outline=color, width=3)
            else:
                index.line((29, 10, 29, 26), fill=color, width=3)
                index.line((24, 10, 31, 10), fill=color, width=2)
                index.arc((17, 19, 30, 34), 0, 184, fill=color, width=3)
        else:
            put(patch, glyph, FACES[style % len(FACES)], rank_size, 24, 10, color)
        put(patch, SUITS[suit], SYMBOLS, 25, 24, 38, color)
        face.alpha_composite(patch.crop((2, 0, 46, 61)), (x - 22, 0))
        face.alpha_composite(patch.crop((2, 0, 46, 61)).rotate(180), (x - 22, CARD_HEIGHT - 61))

    if 4 <= rank <= 6:
        draw.rectangle((38, 46, 170, 258), fill="#e9dbaa", outline="#2d537d", width=2)
        draw.polygon([(39, 190), (121, 47), (169, 65), (85, 243)], fill="#254574")
        draw.polygon([(47, 167), (74, 60), (144, 136), (118, 251)], fill="#b02937")
        for y in range(72, 239, 34):
            draw.ellipse((73, y, 133, y + 22), outline="#272727", width=3, fill="#d7b850")
    elif rank == 7:
        put(face, SUITS[suit], SYMBOLS, 85, CARD_WIDTH / 2, 120, color)
    else:
        columns = (62, CARD_WIDTH - 62)
        for y in (62, 114, 166, 218):
            for x in columns:
                put(face, SUITS[suit], SYMBOLS, 52, x, y, color)
        if rank in (2, 3):
            put(face, SUITS[suit], SYMBOLS, 48, 104, 94, color)
        if rank == 3:
            put(face, SUITS[suit], SYMBOLS, 48, 104, 175, color)
    return face


def background():
    image = Image.new("RGBA", (WIDTH, HEIGHT), "#85887e")
    drawing = ImageDraw.Draw(image)
    drawing.polygon([(0, 30), (WIDTH, 177), (WIDTH, 505), (0, 398)], fill="#9f9d90")
    drawing.line([(0, 160), (WIDTH, 378)], fill="#555f5e", width=9)
    drawing.line([(650, 0), (570, HEIGHT)], fill="#63635e", width=12)
    drawing.ellipse((-285, 315, 500, 880), outline="#aaa99b", width=14)
    return image


def place(scene, card, x, y, angle, scale, style, tilt):
    face = card_face(card, style)
    scaled_width, scaled_height = round(CARD_WIDTH * scale), round(CARD_HEIGHT * scale)
    face = face.resize((scaled_width, scaled_height), Image.Resampling.LANCZOS)
    if tilt:
        # Shear the card along its long edge as a lightweight oblique-view approximation.
        offset = tilt * scaled_height / 2
        face = face.transform(face.size, Image.Transform.AFFINE, (1, -tilt, offset, 0, 1, 0),
                              Image.Resampling.BICUBIC)
    face = face.rotate(angle, Image.Resampling.BICUBIC, expand=True)
    origin = (round(x - face.width / 2), round(y - face.height / 2))
    shadow = Image.new("RGBA", face.size, "#211f24")
    shadow.putalpha(face.getchannel("A").point(lambda value: value // 4))
    scene.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(3)), (origin[0] + 3, origin[1] + 4))
    scene.alpha_composite(face, origin)

    corners = []
    radians = math.radians(angle)
    for card_y in (REFERENCE_Y, CARD_HEIGHT - REFERENCE_Y):
        for card_x in (REFERENCE_X, CARD_WIDTH - REFERENCE_X):
            dx = (card_x - CARD_WIDTH / 2 + tilt * (card_y - CARD_HEIGHT / 2)) * scale
            dy = (card_y - CARD_HEIGHT / 2) * scale
            corners.append((x + math.cos(radians) * dx + math.sin(radians) * dy,
                            y - math.sin(radians) * dx + math.cos(radians) * dy,
                            angle if card_y == REFERENCE_Y else angle + 180))
    return card, corners


def save(name, scene, expected, exposure=1):
    image = scene.convert("RGB").filter(ImageFilter.GaussianBlur(.45))
    if exposure != 1:
        image = ImageEnhance.Brightness(image).enhance(exposure)
    image.save(OUTPUT / (name + ".jpg"), quality=89)
    with (OUTPUT / (name + ".txt")).open("w", encoding="ascii") as truth:
        for card, corners in expected:
            truth.write(str(card) + " " + " ".join(f"{x:.1f} {y:.1f} {angle:.1f}" for x, y, angle in corners) + "\n")


for number in range(32):
    scene = background()
    expected = place(scene, number, 278 + number % 3 * 117, 224 + number % 2 * 100,
                     (number * 29 + 13) % 360, .78 + number % 3 * .1, number % 2, (number % 3 - 1) * .08)
    save(f"single-{number:02}", scene, [expected])

# The reference pile contains a ten of diamonds, nine of spades and king of diamonds.
for frame in range(3):
    scene = background()
    expected = [
        place(scene, 11, 318 + frame * 7, 319, 86, 1.20, 1, -.07),
        place(scene, 26, 334 + frame * 7, 249, -24, 1.21, 0, .05),
        place(scene, 14, 443 + frame * 7, 298, -59 + frame * 2, 1.17, 1, -.06),
    ]
    save(f"pile-{frame}", scene, expected)
    if frame == 0:
        save("pile-dim", scene, expected, exposure=.8)

scene = background()
expected = [
    place(scene, 6, 244, 267, 45, 1.08, 1, -.02),
    place(scene, 15, 329, 229, 17, 1.08, 0, .08),
    place(scene, 23, 408, 224, -7, 1.08, 1, -.04),
    place(scene, 31, 495, 271, -27, 1.08, 0, -.06),
]
save("fan", scene, expected)
save("fan-dim", scene, expected, exposure=.8)
save("empty", background(), [])

# Approximate the spacing, contrast, perspective and exposed indices of the reported deck.
WIDTH, HEIGHT = 1140, 840
scene = background()
expected = [
    place(scene, 23, 119, 425, 8, .83, 2, .025),
    place(scene, 19, 306, 237, 11, .82, 2, -.03),
    place(scene, 30, 505, 245, 2, .79, 2, .06),
    place(scene, 22, 699, 228, -3, .78, 2, .015),
    place(scene, 20, 891, 244, -7, .80, 2, .07),
    place(scene, 2, 1036, 182, -11, .66, 2, .04),
    place(scene, 10, 298, 593, -8, .89, 2, -.06),
    place(scene, 28, 519, 582, 1, .89, 2, .045),
    place(scene, 27, 739, 585, 8, .88, 2, -.05),
    place(scene, 4, 959, 591, 6, .88, 2, -.02),
]
save("many-cards", scene, expected)

scene = background()
king = place(scene, 30, 548, 471, 28, 1.38, 2, .04)
save("king-on-glass", scene, [king], exposure=.90)

for rank in (3, 4):
    for suit in range(4):
        scene = background()
        card = suit * 8 + rank
        expected = place(scene, card, 507, 414, 27 + suit * 79, .69 + suit * .03, 2, -.06)
        save(f"narrow-index-{card}", scene, [expected], exposure=.83)


scene = background()
place(scene, 27, 547, 427, -19, .92, 3, -.07)
save("clipped-ten", scene, [])

blank = Image.new("RGBA", (CARD_WIDTH, CARD_HEIGHT))
ImageDraw.Draw(blank).rounded_rectangle((0, 0, CARD_WIDTH - 1, CARD_HEIGHT - 1),
                                      radius=10, fill="#dadbe3")
scene = background()
scene.alpha_composite(blank.rotate(31, expand=True), (371, 241))
save("outline-only", scene, [])
