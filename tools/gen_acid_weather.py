"""Draws the acid rain texture of the storm's weather layer (deterministic, own art).

The game stretches the 64 x 256 rain texture over each column of falling rain and scrolls it down, so the drops are
thin vertical streaks: a bright lime head at the bottom (the leading end), a green body and a tail that fades out.

    python tools/gen_acid_weather.py
writes src/main/resources/acid-weather/assets/minecraft/textures/environment/rain.png
"""
from pathlib import Path
import random

from PIL import Image

WIDTH, HEIGHT = 64, 256
OUT = Path(__file__).resolve().parent.parent / "src/main/resources/acid-weather/assets/minecraft/textures/environment/rain.png"

HEAD = (196, 255, 96)
BODY = (112, 232, 44)
TAIL = (58, 168, 30)


def mix(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def main():
    rng = random.Random(0xAC1D)
    image = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    pixels = image.load()
    # Drops sit in lanes two pixels apart so neighbours never touch; each lane holds a few drops down the texture.
    for lane in range(0, WIDTH, 2):
        y = rng.randrange(HEIGHT)
        for _ in range(rng.choice((1, 2, 2, 3))):
            length = rng.randrange(9, 19)
            x = lane + rng.randrange(2)
            for k in range(length):
                t = k / (length - 1)
                # t = 0 at the tail (top), 1 at the head (bottom, the end that leads the fall).
                if t > 0.85:
                    colour, alpha = HEAD, 235
                elif t > 0.35:
                    colour, alpha = mix(TAIL, BODY, (t - 0.35) / 0.5), round(150 + 70 * t)
                else:
                    colour, alpha = TAIL, round(70 + 200 * t)
                pixels[x, (y + k) % HEIGHT] = colour + (alpha,)
            y = (y + length + rng.randrange(40, 110)) % HEIGHT
    OUT.parent.mkdir(parents=True, exist_ok=True)
    image.save(OUT)
    print("wrote", OUT)


if __name__ == "__main__":
    main()
