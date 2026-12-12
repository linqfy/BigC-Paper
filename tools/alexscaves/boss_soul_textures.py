"""Dibuja las texturas (16x16) de las almas de los bosses de Alex's Caves y las copia al pack de Java y de Bedrock.

Uso manual (no corre en el build):
    python -I tools/alexscaves/boss_soul_textures.py <repo>

Cada alma es un objeto del boss: hueso de dinosaurio (Luxtructosaurio), espina radiactiva (Tremorzilla), diente
podrido (Hullbreaker) y garra olvidada (Forsaken). Se dibujan con una grilla de letras y una paleta, así se pueden
retocar a mano.
"""
import os
import sys

from PIL import Image

SOULS = {
    # Hueso de dinosaurio, con grietas de magma (el Luxtructosaurio vive en la lava).
    "luxtructosaurus": ({
        "o": (58, 38, 30), "b": (238, 226, 196), "s": (200, 184, 150), "d": (152, 132, 102),
        "m": (255, 120, 20), "y": (255, 214, 64),
    }, [
        "..........ooo...",
        ".........obbbo..",
        "........obbsbbo.",
        "........obsbbdo.",
        ".........obbdo..",
        "........obmbo...",
        ".......obbmo....",
        "......obbyo.....",
        ".....obmbo......",
        "....obbmo.......",
        "..oobbdo........",
        ".obbsbdo........",
        "obbsbbdo........",
        "obbbdo..........",
        ".odddo..........",
        "..ooo...........",
    ]),
    # Espina dorsal radiactiva del Tremorzilla.
    "tremorzilla": ({
        "o": (24, 40, 22), "g": (64, 120, 52), "l": (118, 196, 84), "n": (186, 255, 92), "w": (240, 255, 200),
    }, [
        ".......o........",
        "......ono.......",
        "......olo.......",
        ".....olnlo......",
        ".....olwlo......",
        "....oglnlgo.....",
        "....oglwlgo.....",
        "...ogglnlggo....",
        "...ogllwllgo....",
        "..ogglnwnlggo...",
        "..oglllnlllgo...",
        ".ogglllllllggo..",
        ".oggggllllgggo..",
        "oogggggggggggoo.",
        "ooooooooooooooo.",
        "................",
    ]),
    # Diente podrido del Hullbreaker (el de las profundidades).
    "hullbreaker": ({
        "o": (40, 34, 24), "t": (214, 200, 150), "s": (176, 158, 106), "r": (104, 82, 46),
        "k": (60, 50, 30), "a": (70, 120, 96),
    }, [
        "....oooooooo....",
        "...ottttsssro...",
        "..otttttssssro..",
        "..ottkttsssrro..",
        "..otttttsakrro..",
        "...otttssssro...",
        "...ottssaskro...",
        "....otssssro....",
        "....otsskrro....",
        ".....otssro.....",
        ".....otsaro.....",
        "......otsro.....",
        "......otro......",
        ".......oro......",
        ".......oo.......",
        "................",
    ]),
    # Garra olvidada del Forsaken: una garra curva, oscura, con la punta pálida.
    "forsaken": ({
        "o": (16, 14, 20), "c": (56, 52, 64), "l": (96, 90, 108), "p": (214, 206, 220), "w": (250, 248, 252),
    }, [
        "................",
        "......oooo......",
        "....oolcccoo....",
        "...olcccccclo...",
        "..olcccoooccpo..",
        "..olcco...ocppo.",
        ".olcco.....opwo.",
        ".olcco......owo.",
        ".olcco.......o..",
        ".olccco.........",
        "..olccco........",
        "..olcccco.......",
        "...olllcco......",
        "....oooooo......",
        "................",
        "................",
    ]),
}


def draw(palette, rows):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for y, row in enumerate(rows):
        assert len(row) == 16, (y, row)
        for x, cell in enumerate(row):
            if cell != ".":
                image.putpixel((x, y), palette[cell] + (255,))
    return image


def main(argv):
    if len(argv) != 2:
        print(__doc__)
        return 2
    repo = argv[1]
    targets = [os.path.join(repo, "resourcepack/java/assets/alexscaves/textures/item"),
               os.path.join(repo, "resourcepack/bedrock/textures/alexscaves/item")]
    for boss, (palette, rows) in SOULS.items():
        image = draw(palette, rows)
        for folder in targets:
            os.makedirs(folder, exist_ok=True)
            image.save(os.path.join(folder, "soul_%s.png" % boss), optimize=True)
        print("soul_%s.png" % boss)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
