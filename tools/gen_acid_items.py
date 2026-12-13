"""Deterministically draw the Acid Rain item textures.

Vanilla-style 16x16 item icons (a fill drawn from a character grid, then a 1 px outline made of a
darker shade of the colour next to it), the worn texture shared by the gas mask and the acid suit
(64x32 humanoid armour layout) and the view through the gas mask (a camera overlay).

    python tools/gen_acid_items.py            # writes into resourcepack/{shared,java,bedrock}
    python tools/gen_acid_items.py --preview  # also writes build/visual-previews/acid_items.png
"""
import argparse
import os

from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.path.join(ROOT, "resourcepack", "java", "assets", "bigcasares")
BEDROCK = os.path.join(ROOT, "resourcepack", "bedrock")
# The registry's item textures: the pack build copies these over the Java and Bedrock ones.
SHARED = os.path.join(ROOT, "resourcepack", "shared")

# One material ramp per surface. The same codes paint the inventory sprites and armour UVs.
PALETTE = {
    "k": (15, 32, 34), "d": (24, 52, 52), "p": (34, 75, 70), "j": (46, 102, 87),
    "t": (75, 139, 117), "m": (133, 194, 162), "M": (193, 230, 194), "W": (236, 246, 214),
    "b": (119, 78, 44), "B": (180, 132, 69), "y": (229, 183, 96), "Y": (250, 221, 132),
    "g": (94, 143, 50), "a": (165, 215, 53), "A": (214, 246, 88), "L": (241, 255, 161),
    "u": (50, 102, 107), "v": (80, 155, 151), "V": (145, 218, 197),
    "c": (178, 90, 65), "C": (229, 135, 100),
    # The protective gear: hazard yellow, black rubber, steel and green lenses.
    "h": (122, 88, 18), "H": (201, 152, 28), "Q": (242, 196, 52), "q": (255, 233, 138),
    "r": (26, 27, 30), "R": (50, 53, 58), "G": (88, 93, 100), "S": (150, 156, 162),
    "e": (34, 104, 38), "E": (96, 206, 62), "F": (210, 255, 160),
}

ICONS = {
    # Narrow neck, conical flask, brass stopper and graduated amber reagent.
    "nitric_acid": [
        "................",
        "......Byyy......",
        "......bbBB......",
        "......MVVu......",
        "......W..u......",
        "......V..u......",
        ".....MV..vu.....",
        ".....W...Mu.....",
        "....MV...uvu....",
        "...MWYYyyyBvu...",
        "...VYYyyyyBMu...",
        "..MWYyyBBByyvu..",
        "..VYyyyBBBBBBu..",
        "..VBBbbbbbbbBu..",
        "...mVVmmmmmmu...",
        "................",
    ],
    # A splash flask, with a stoppered neck cocked to one side above a round belly.
    "acid_rain_flask": [
        "................",
        ".........BB.....",
        "........yyBB....",
        "........MBbB....",
        ".......MVvu.....",
        ".....MVVVvu.....",
        "....MWvvvuuv....",
        "...MWvavvgguV...",
        "...WVAAaagggu...",
        "...VLAaaagLau...",
        "...VaaaaaAgau...",
        "...vgaaAaaagu...",
        "....uggaaggu....",
        ".....uggggu.....",
        "......uuuu......",
        "................",
    ],
    # Hazard umbrella: yellow and black panels, a scalloped hem, a steel shaft and a crook handle.
    "acid_umbrella": [
        "................",
        ".......SG.......",
        "....qqqqqqqq....",
        "...GGQQQQQQGG...",
        "..qqRRQQQQRRqq..",
        ".QQQRRQQQQRRQQQ.",
        ".HHHrrHHHHrrHHH.",
        "..H.rr.HS.rr.H..",
        "........S.......",
        "........S.......",
        "........S.......",
        "........S.......",
        "........B.......",
        ".....b..B.......",
        "......BBb.......",
        "................",
    ],
    # Black rubber face piece, two green lenses and a round filter with a hazard band.
    "gas_mask": [
        "................",
        "....rRRRRRRr....",
        "...rRGGGGGGRr...",
        "..rRGRRRRRRGRr..",
        "..RGReeRReeRGR..",
        ".rRReFEeeEFeRRr.",
        ".rRReEEeeEEeRRr.",
        ".rRRReeRReeRRRr.",
        "..rRRRRGGRRRRr..",
        "...rRRGSSGRRr...",
        "....rGSHHSGr....",
        "....rGQqqQGr....",
        "....rGSHHSGr....",
        ".....rGSSGr.....",
        "......rrrr......",
        "................",
    ],
    # Hazmat jacket: hazard yellow with a sealed black zip and reflective bands.
    "acid_suit": [
        "................",
        "...HQQh..hQQH...",
        "..HQqQQhhQQqQH..",
        ".HQqQQQQQQQQqQH.",
        ".HQQQQQGGQQQQQH.",
        ".HQrrrQGGQrrrQH.",
        ".hQSSSQGGQSSSQh.",
        ".hQQQQQGGQQQQQh.",
        "..hQQQQGGQQQQh..",
        "...QQQQGGQQQQ...",
        "...QrrrGGrrrQ...",
        "...QSSSGGSSSQ...",
        "...HQQQGGQQQH...",
        "...hHHHrrHHHh...",
        "................",
        "................",
    ],
    # A squat ceramic medicine canister with a screw cap and coral medical cross.
    "antacid": [
        "................",
        ".....ByyByB.....",
        ".....bBBBBb.....",
        "......mMMm......",
        "....mWWWWMMm....",
        "....WWMMmMMm....",
        "...MWjjjjjjtm...",
        "...MWjWWWWWjt...",
        "...MWjWWCWWjt...",
        "...MWjWCCCWjt...",
        "...MWjWWCWWjt...",
        "...MWjWWWWWjt...",
        "....Mmmmmmmm....",
        "....tmMMMMmt....",
        ".....pttttp.....",
        "................",
    ],
}


def colour(key):
    return PALETTE[key]


def shade(rgb, factor):
    return tuple(max(0, min(255, round(c * factor))) for c in rgb)


def icon(rows):
    """A 16x16 icon: the grid's fill plus an outline in a darker shade of the neighbouring fill."""
    assert len(rows) == 16 and all(len(r) == 16 for r in rows), rows
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    filled = {}
    for y, row in enumerate(rows):
        for x, key in enumerate(row):
            if key != ".":
                filled[(x, y)] = colour(key)
    for (x, y), rgb in filled.items():
        image.putpixel((x, y), (*rgb, 255))
    for y in range(16):
        for x in range(16):
            if (x, y) in filled:
                continue
            near = [filled[p] for p in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)) if p in filled]
            if near:
                # The darkest neighbour sets the outline, so light glass still gets a firm edge.
                base = min(near, key=sum)
                image.putpixel((x, y), (*shade(base, 0.42), 255))
    return image


def worn_gear():
    """Paint the armour in the native 64x32 humanoid UV layout: the gas mask on the head, the hazmat jacket on
    the body and arms (rubber gloves at the cuffs)."""
    image = Image.new("RGBA", (64, 32))

    def face(u, v, rows):
        for y, row in enumerate(rows):
            for x, key in enumerate(row):
                image.putpixel((u + x, v + y), (*colour(key), 255))

    # Head: the mask's front with its lenses and filter, a strap around the sides and back.
    strap = ["RRRRRRRR", "RRRRRRRR", "GGGGGGGG", "RRRRRRRR", "RRRRRRRR", "rRRRRRRr", "rrRRRRrr", "rrrrrrrr"]
    face(0, 8, strap)
    face(16, 8, strap)
    face(24, 8, strap)
    face(8, 0, ["rRRRRRRr", "RRGGGGRR", "RRRRRRRR", "RRRRRRRR", "RRRRRRRR", "RRRRRRRR", "RRGGGGRR", "rRRRRRRr"])
    face(16, 0, ["rrrrrrrr"] * 8)
    face(8, 8, ["rRRRRRRr", "RGRRRRGR", "RFEReFER", "REERREER", "RRRGGRRR", "rRGSSGRr", "rrGHHGrr", "rrGSSGrr"])

    # Body: the jacket, zipped down the front, reflective bands at chest and hem, a hazard mark on the back.
    face(20, 16, ["QQQQQQQQ", "QHHHHHHQ", "QHHHHHHQ", "QQQQQQQQ"])
    face(28, 16, ["hhhhhhhh"] * 4)
    face(20, 20, ["QqQQQQqQ", "QQQGGQQQ", "QQQGGQQQ", "rrrGGrrr", "SSSGGSSS", "QQQGGQQQ",
                  "QQQGGQQQ", "QQQGGQQQ", "rrrGGrrr", "SSSGGSSS", "HHHGGHHH", "hhhrrhhh"])
    face(32, 20, ["QQQQQQQQ", "QQQQQQQQ", "QQQEEQQQ", "QQEFFEQQ", "QQQEEQQQ", "QQQQQQQQ",
                  "QQQQQQQQ", "QQQQQQQQ", "rrrrrrrr", "SSSSSSSS", "HHHHHHHH", "hhhhhhhh"])
    side = ["QQQQ", "QQQQ", "QQQQ", "rrrr", "SSSS", "QQQQ", "QQQQ", "QQQQ", "rrrr", "SSSS", "HHHH", "hhhh"]
    face(16, 20, side)
    face(28, 20, side)

    # Arms: sleeves with a reflective band, black rubber gloves.
    face(44, 16, ["QQQQ", "QqqQ", "QqqQ", "QQQQ"])
    face(48, 16, ["rrrr", "rRRr", "rRRr", "rrrr"])
    sleeve = ["QqqQ", "QQQQ", "QQQQ", "rrrr", "SSSS", "QQQQ", "QQQQ", "HHHH", "rrrr", "RRRR", "RGGR", "rrrr"]
    for u in (40, 44, 48, 52):
        face(u, 20, sleeve)
    return image


def mask_view(width=512, height=256):
    """The view through the gas mask: two round lenses that meet over the nose, black rubber around them, a thin
    lit rim and a little mist at the foot of each glass. The middle of the view stays clear."""
    w, h = 256, 128
    image = Image.new("RGBA", (w, h))
    pixels = image.load()
    lenses = ((88, 62, 77, 56), (168, 62, 77, 56))

    def inside(x, y, grow=0.0):
        best = -1.0
        for cx, cy, rx, ry in lenses:
            d = ((x - cx) / (rx + grow)) ** 2 + ((y - cy) / (ry + grow)) ** 2
            best = max(best, 1 - d)
        return best

    for y in range(h):
        for x in range(w):
            depth = inside(x + 0.5, y + 0.5)
            if depth >= 0.06:
                # Mist settles at the bottom of each lens.
                if y > 100 and depth < 0.2:
                    pixels[x, y] = (196, 220, 200, 70)
                continue
            if depth >= 0.0:
                # The lit rim of the glass, brighter at the top.
                pixels[x, y] = (150, 170, 160, 170) if y < 64 else (70, 86, 80, 200)
            elif depth > -0.05:
                pixels[x, y] = (24, 26, 28, 236)
            else:
                pixels[x, y] = (14, 15, 17, 246)
    return image.resize((width, height), Image.Resampling.NEAREST)


def save(image, *parts):
    path = os.path.join(*parts)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    image.save(path, optimize=True)
    return path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--preview", action="store_true")
    args = parser.parse_args()
    written = []
    icons = {}
    for name, rows in ICONS.items():
        icons[name] = icon(rows)
        written.append(save(icons[name], JAVA, "textures", "item", name + ".png"))
        written.append(save(icons[name], BEDROCK, "textures", "item", name + ".png"))
        written.append(save(icons[name], SHARED, "textures", "item", name + ".png"))
    gear = worn_gear()
    written.append(save(gear, JAVA, "textures", "entity", "equipment", "humanoid", "acid_gear.png"))
    view = mask_view()
    written.append(save(view, JAVA, "textures", "misc", "gas_mask.png"))
    if args.preview:
        sheet = Image.new("RGBA", (len(icons) * 144 + 16 + 64 * 6 + 16, 160), (58, 58, 62, 255))
        x = 16
        for image in icons.values():
            sheet.alpha_composite(image.resize((128, 128), Image.NEAREST), (x, 16))
            x += 144
        sheet.alpha_composite(gear.resize((384, 192), Image.NEAREST).crop((0, 0, 384, 144)), (x, 8))
        written.append(save(sheet, ROOT, "build", "visual-previews", "acid_items.png"))
        scene = Image.new("RGBA", view.size, (120, 150, 110, 255))
        scene.alpha_composite(view)
        written.append(save(scene, ROOT, "build", "visual-previews", "gas_mask_view.png"))
    for path in written:
        print(os.path.relpath(path, ROOT))


if __name__ == "__main__":
    main()
