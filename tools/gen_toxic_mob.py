#!/usr/bin/env python3
"""Deterministically assemble the three Acid Rain BetterModel models.

Three creatures that read apart at a glance, in vanilla-Minecraft style (whole-pixel boxes,
1 texture pixel per model pixel): an acid slime (a glossy, see-through cube of goo with a core,
bubbles and eyes), a corroded zombie (oxidised skin, rags, burns that show bone, a rusted
pauldron) and a spitter (a hunched, crested marsh creature with a glowing acid sac under its snout).
Luminous chartreuse is the shared accent for drips, eyes and glowing parts.

Each cube face owns a private rectangle of the texture (cubes that declare the same `share`
key reuse one set of rectangles, like mirrored limbs in vanilla). Glowing parts are separate
"overlay" cubes, a hair larger than the body cube they cover, painted with transparency so
only the neon pixels exist; they live in the bones named AcidGlow / HeadGlow / ArmGlow /
ThroatGlow, which the plugin lights at full brightness. Faces that are entirely transparent
all point at one shared transparent texel. The painted PNG is also written to
resourcepack/sources/<model>_painted.png (editable source).
Needs Pillow + numpy. Cube rotations stay single-axis in 22.5 degree steps (what Java item
models accept); angled limbs come from bone rotations instead. Animations are baked.

    python tools/gen_toxic_mob.py
"""
import base64
import json
import math
import uuid
import zlib
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "src/main/resources/bettermodel/models"
SOURCES = ROOT / "resourcepack/sources"
TEX_CHOICES = (64, 128)
NAMESPACE = uuid.UUID("5f2b1111-0000-4000-8000-000000000020")
GLOW = ("AcidGlow", "HeadGlow", "ArmGlow", "ThroatGlow")
ALLOWED_ANGLES = (-45, -22.5, 0, 22.5, 45)
FACES = ("north", "south", "east", "west", "up", "down")
OVERLAY_GROW = 0.2


# ---- palette and pixel painters ---------------------------------------------------------

COL = {
    "k": (15, 28, 30), "d": (27, 47, 46), "m": (48, 81, 72), "l": (91, 128, 106),
    "v": (35, 75, 52), "b": (173, 188, 151), "B": (222, 226, 180),
    "h": (92, 145, 51), "g": (173, 220, 56), "G": (217, 244, 98), "w": (242, 251, 188),
    # Thin membrane, light catching a fold, pooled edge, and a pocket above the liquid.
    "s": (110, 182, 100, 174), "S": (172, 220, 138, 216), "x": (45, 107, 68, 218),
    "e": (76, 147, 104, 130),
    # Corroded hide and the surviving metal on the shoulder.
    "z": (81, 113, 90), "Z": (128, 158, 119), "r": (44, 78, 75), "R": (30, 53, 56),
    "i": (131, 156, 131), "o": (164, 113, 60), "O": (96, 72, 48), "Y": (219, 172, 92),
    # Spitter hide and the pale cartilage framing the throat.
    "p": (54, 88, 90), "P": (94, 143, 133), "f": (144, 181, 147),
}
TONES = {
    "dark": (("k", .12), ("d", .42), ("m", .32), ("v", .10), ("l", .04)),
    "grey": (("d", .18), ("m", .48), ("l", .34)),
    "bone": (("l", .22), ("b", .48), ("B", .30)),
    "acid": (("g", .55), ("G", .2), ("h", .25)),
    "zskin": (("z", .56), ("Z", .16), ((69, 96, 81), .24), ("m", .04)),
    "rags": (("r", .54), ("R", .36), ("m", .10)),
    "rust": (("O", .18), ("o", .53), ("i", .22), ("Y", .07)),
    "marsh_hide": (("p", .62), ((66, 104, 100), .26), ("P", .08), ("m", .04)),
}


def colour(c):
    return COL[c] if isinstance(c, str) else c


class Canvas:
    def __init__(self, w, h):
        self.w, self.h = w, h
        self.a = np.zeros((h, w, 4), np.uint8)

    def put(self, x, y, c):
        if 0 <= x < self.w and 0 <= y < self.h:
            rgba = colour(c)
            self.a[y, x] = rgba if len(rgba) == 4 else (*rgba, 255)

    def empty(self, x, y):
        return 0 <= x < self.w and 0 <= y < self.h and self.a[y, x, 3] == 0

    def blank(self):
        return not self.a[..., 3].any()


def paint_base(cv, tone, face, rng):
    choices = TONES[tone]
    colours = [colour(c) for c, _ in choices]
    weights = np.array([w for _, w in choices], float)
    picks = rng.choice(len(colours), size=((cv.h + 1) // 2, (cv.w + 1) // 2), p=weights / weights.sum())
    for y in range(cv.h):
        for x in range(cv.w):
            c = colours[picks[y // 2, x // 2]]
            cv.a[y, x] = c if len(c) == 4 else (*c, 255)
    if face in ("north", "south", "east", "west") and cv.h >= 4 and tone in ("dark", "grey"):
        for x in range(cv.w):  # chunky bevel: lit top row, shaded bottom row
            if rng.random() < .55:
                cv.put(x, 0, colours[-2] if tone == "dark" else colours[-1])
            if rng.random() < .55:
                cv.put(x, cv.h - 1, colours[0])


def rows_op(rows, ox=0, oy=0, exact=True):
    def op(cv, face, rng):
        if exact and (len(rows) != cv.h or any(len(r) != cv.w for r in rows)):
            raise ValueError(f"art {len(rows[0])}x{len(rows)} does not fit face {face} {cv.w}x{cv.h}: {rows}")
        for y, row in enumerate(rows):
            for x, ch in enumerate(row):
                if ch != ".":
                    cv.put(ox + x, oy + y, ch)
    return op


def stamp(rows, x, y):
    return rows_op(rows, x, y, exact=False)


def pix(points):
    def op(cv, face, rng):
        for (x, y), ch in points.items():
            cv.put(x, y, ch)
    return op


def hline(y, ch, x0=0, x1=None):
    def op(cv, face, rng):
        for x in range(x0, cv.w if x1 is None else x1):
            cv.put(x, y, ch)
    return op


def line_points(a, b):
    (x0, y0), (x1, y1) = a, b
    dx, dy = abs(x1 - x0), -abs(y1 - y0)
    sx, sy = (1 if x0 < x1 else -1), (1 if y0 < y1 else -1)
    err, out = dx + dy, []
    while True:
        out.append((x0, y0))
        if (x0, y0) == (x1, y1):
            return out
        e2 = 2 * err
        if e2 >= dy:
            err, x0 = err + dy, x0 + sx
        if e2 <= dx:
            err, y0 = err + dx, y0 + sy


def glow_path(cv, path, rng, halo=True):
    cells = set(path)
    for i, (x, y) in enumerate(path):
        cv.put(x, y, "G" if i % 5 == 3 else "g")
    if halo:
        for x, y in path:
            for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
                if (nx, ny) not in cells and cv.empty(nx, ny) and rng.random() < .45:
                    cv.put(nx, ny, "h")
            # opaque (body) canvases have no empty pixels: halo only where it is not neon
    return cells


def poly(points, halo=True):
    def op(cv, face, rng):
        path = []
        for a, b in zip(points, points[1:]):
            path += line_points(a, b)
        glow_path(cv, path, rng, halo)
    return op


def cracks(n, lo=4, hi=9):
    def op(cv, face, rng):
        for _ in range(n):
            x, y = int(rng.integers(0, cv.w)), int(rng.integers(0, cv.h))
            dx, dy = ((0, 1), (1, 1), (-1, 1), (1, 0), (-1, 0))[int(rng.integers(0, 5))]
            path = []
            for _ in range(int(rng.integers(lo, hi + 1))):
                path.append((x, y))
                if rng.random() < .6:
                    x, y = x + dx, y + dy
                else:
                    x, y = x + (1 if rng.random() < .5 else -1) * (dy != 0), y + (dx != 0)
            glow_path(cv, [p for p in path if 0 <= p[0] < cv.w and 0 <= p[1] < cv.h], rng)
    return op


def spots(n):
    def op(cv, face, rng):
        for _ in range(n):
            x, y = int(rng.integers(0, max(1, cv.w - 1))), int(rng.integers(0, max(1, cv.h - 1)))
            for dx in (0, 1):
                for dy in (0, 1):
                    cv.put(x + dx, y + dy, "g")
            cv.put(x, y, "G")
            for px, py in ((x - 1, y), (x + 2, y + 1), (x + 1, y + 2)):
                if cv.empty(px, py):
                    cv.put(px, py, "h")
    return op


def drips(n, lo=2, hi=5):
    def op(cv, face, rng):
        used = set()
        for _ in range(n):
            x = int(rng.integers(0, cv.w))
            if x in used or x - 1 in used or x + 1 in used:
                continue
            used.add(x)
            length = int(rng.integers(lo, min(hi, cv.h - 1) + 1))
            for y in range(length):
                cv.put(x, y, "g")
            cv.put(x, length, "G")
    return op


def fill(ch):
    def op(cv, face, rng):
        for y in range(cv.h):
            for x in range(cv.w):
                cv.put(x, y, ch)
    return op


def crystal(cv, face, rng):
    """Acid crystal: neon body, dim edges, bright facet streak."""
    for y in range(cv.h):
        for x in range(cv.w):
            edge = x == 0 or x == cv.w - 1
            cv.put(x, y, "h" if edge and cv.w > 2 else "g")
    for y in range(0, cv.h, 2):
        cv.put(min(cv.w - 1, 1) if cv.w > 2 else 0, y, "G")
    if face in ("north", "south", "east", "west"):
        cv.put(cv.w // 2, 0, "w")


def drip_strand(cv, face, rng):
    for y in range(cv.h):
        cv.put(0, y, "g")
    cv.put(0, cv.h - 1, "G")


def as_ops(spec):
    if spec is None:
        return []
    if callable(spec):
        return [spec]
    if spec and isinstance(spec[0], str):
        return [rows_op(spec)]
    return list(spec)


# ---- png / packing ---------------------------------------------------------------------

def _chunk(tag, data):
    body = tag + data
    return len(data).to_bytes(4, "big") + body + zlib.crc32(body).to_bytes(4, "big")


def encode_png(rgba):
    """Deterministic RGBA PNG bytes (no ancillary chunks, fixed compression)."""
    h, w = rgba.shape[:2]
    raw = b"".join(b"\x00" + rgba[y].tobytes() for y in range(h))
    header = w.to_bytes(4, "big") + h.to_bytes(4, "big") + bytes((8, 6, 0, 0, 0))
    return (b"\x89PNG\r\n\x1a\n" + _chunk(b"IHDR", header)
            + _chunk(b"IDAT", zlib.compress(raw, 9)) + _chunk(b"IEND", b""))


def pack_tiles(requests, size):
    """Tight shelf packing (no gutter: one texel is one model pixel); None when it overflows."""
    x = y = shelf = 0
    placed = {}
    for key, w, h in sorted(requests, key=lambda r: (-r[2], -r[1], str(r[0]))):
        if x + w > size:
            x, y, shelf = 0, y + shelf, 0
        if y + h > size or w > size:
            return None
        placed[key] = (x, y, w, h)
        x, shelf = x + w, max(shelf, h)
    return placed


def whole(value):
    return max(1, math.ceil(value - 1e-6))


class Model:
    def __init__(self, name, body_name, origin):
        self.name, self.body_name = name, body_name
        self.cubes, self.groups, self.animations = {}, {}, []
        self.bone("Root", None, [0, 0, 0])
        self.bone(body_name, "Root", origin)

    def uid(self, label):
        return str(uuid.uuid5(NAMESPACE, self.name + "/" + label))

    def bone(self, name, parent, origin, rotation=(0, 0, 0)):
        if name in self.groups:
            raise ValueError("Duplicate bone: " + name)
        self.groups[name] = {"name": name, "uuid": self.uid("bone/" + name),
            "export": True, "origin": list(origin), "rotation": list(rotation),
            "children": [], "visibility": True, "shade": True, "mirror_uv": False}
        if parent:
            self.groups[parent]["children"].append(self.groups[name]["uuid"])

    def cube(self, name, start, end, bone, tone="dark", art=None, share=None, axis=None, angle=0.0,
             origin=None, texdims=None, overlay=False):
        """tone=None (or overlay) paints on a transparent canvas: only the art shows."""
        if name in self.cubes:
            raise ValueError("Duplicate cube: " + name)
        start, end = [min(a, b) for a, b in zip(start, end)], [max(a, b) for a, b in zip(start, end)]
        size = [end[i] - start[i] for i in range(3)]
        if min(size) <= 0:
            raise ValueError("Degenerate cube: " + name)
        if angle not in ALLOWED_ANGLES:
            raise ValueError(f"{name}: {angle} is not a Java item-model angle")
        rotation = [0, 0, 0]
        if axis:
            rotation["xyz".index(axis)] = angle
        dims = tuple(texdims) if texdims else tuple(whole(s) for s in size)
        centre = [(start[i] + end[i]) / 2 for i in range(3)]
        self.cubes[name] = {"name": name, "bone": bone, "tone": None if overlay else tone, "art": art or {},
            "share": share, "dims": dims, "from": start, "to": end, "rotation": rotation,
            "origin": list(origin) if origin else centre, "uuid": self.uid("cube/" + name),
            "axis": axis, "angle": angle}
        self.groups[bone]["children"].append(self.cubes[name]["uuid"])

    def over(self, name, base, bone, art, grow=OVERLAY_GROW):
        """Glow overlay hugging an existing cube, transparent except for the neon pixels."""
        b = self.cubes[base]
        self.cube(name, [v - grow for v in b["from"]], [v + grow for v in b["to"]], bone, overlay=True,
                  art=art, axis=b["axis"], angle=b["angle"], origin=b["origin"], texdims=b["dims"])

    def animation(self, name, length, loop, tracks):
        """tracks: {bone: {channel: f(t) -> (x, y, z)}}, baked at 20 fps (10 fps for long loops)."""
        fps = 20 if length <= 1.2 else 10
        steps = max(1, int(round(length * fps)))
        animators = {}
        for bone, channels in tracks.items():
            frames = []
            for channel, fn in channels.items():
                for index in range(steps + 1):
                    time = round(index / fps, 4)
                    xyz = fn(min(time, length))
                    frames.append({"channel": channel, "time": time,
                        "data_points": [dict(zip("xyz", (str(round(value, 3)) for value in xyz)))],
                        "uuid": self.uid(f"frame/{name}/{bone}/{channel}/{index}"),
                        "color": -1, "interpolation": "linear"})
            animators[self.groups[bone]["uuid"]] = {"name": bone, "type": "bone",
                "rotation_global": False, "quaternion_interpolation": False, "keyframes": frames}
        self.animations.append({"name": name, "uuid": self.uid("animation/" + name),
            "length": length, "loop": loop, "override": False, "snapping": fps, "animators": animators})

    @staticmethod
    def face_dims(dims):
        dx, dy, dz = dims
        return {"north": (dx, dy), "south": (dx, dy), "east": (dz, dy), "west": (dz, dy),
                "up": (dx, dz), "down": (dx, dz)}

    def paint_tile(self, cube, face, w, h):
        rng = np.random.default_rng(zlib.crc32(f"{self.name}/{cube['share'] or cube['name']}/{face}".encode()))
        cv = Canvas(w, h)
        if cube["tone"]:
            paint_base(cv, cube["tone"], face, rng)
        art = cube["art"]
        explicit = face in art
        for op in as_ops(art.get(face, art.get("*"))):
            try:
                op(cv, face, rng)
            except ValueError:
                if explicit:  # the "*" default simply skips faces its rows do not fit
                    raise
        return cv

    def build_texture(self):
        """Give every cube face a private rectangle and paint it; picks the smallest texture."""
        tiles = {}  # (owner, face) -> (w, h, cube)
        for cube in self.cubes.values():
            owner = cube["share"] or cube["name"]
            for face, (w, h) in self.face_dims(cube["dims"]).items():
                key = (owner, face)
                if key in tiles and tiles[key][:2] != (w, h):
                    raise ValueError(f"{cube['name']}: shared faces differ in size")
                tiles.setdefault(key, (w, h, cube))
        painted = {key: self.paint_tile(cube, key[1], w, h) for key, (w, h, cube) in tiles.items()}
        clear = ("_clear", "all")
        requests = [(clear, 1, 1)] + [(key, w, h) for key, (w, h, _) in tiles.items() if not painted[key].blank()]
        for size in TEX_CHOICES:
            placed = pack_tiles(requests, size)
            if placed:
                break
        else:
            raise ValueError(self.name + ": faces do not fit the texture")
        rgba = np.zeros((size, size, 4), np.uint8)
        for key, (x, y, w, h) in placed.items():
            if key != clear:
                rgba[y:y + h, x:x + w] = painted[key].a
        cx, cy = placed[clear][:2]
        for cube in self.cubes.values():
            owner = cube["share"] or cube["name"]
            cube["faces"] = {}
            for face in FACES:
                x, y, w, h = placed.get((owner, face), (cx, cy, 1, 1))
                cube["faces"][face] = {"uv": [x, y, x + w, y + h], "texture": 0}
        used = sum(w * h for _, _, w, h in placed.values())
        print(f"{self.name}: texture {size}x{size}, {used} px painted ({100 * used // (size * size)}%)")
        return size, encode_png(rgba)

    def save(self):
        size, texture = self.build_texture()
        ids = {group["uuid"]: name for name, group in self.groups.items()}
        elements = [{"name": c["name"], "type": "cube", "uuid": c["uuid"], "from": c["from"], "to": c["to"],
            "origin": c["origin"], "rotation": c["rotation"], "faces": c["faces"], "box_uv": False,
            "export": True, "autouv": 0, "render_order": "default", "color": 0} for c in self.cubes.values()]

        def tree(name):
            group = self.groups[name]
            return {"uuid": group["uuid"], "isOpen": True,
                "children": [tree(ids[child]) if child in ids else child for child in group["children"]]}

        model = {"meta": {"format_version": "5.0", "model_format": "free", "box_uv": False},
            "name": self.name, "model_identifier": self.name, "visible_box": [3, 3, 0],
            "resolution": {"width": size, "height": size}, "elements": elements,
            "groups": list(self.groups.values()), "outliner": [tree("Root")], "animations": self.animations,
            "textures": [{"name": self.name + ".png", "relative_path": self.name + ".png",
                "id": "0", "uuid": self.uid("texture"), "width": size, "height": size,
                "uv_width": size, "uv_height": size, "internal": True, "saved": True,
                "frame_time": 1, "frame_interpolate": False,
                "visible": True, "render_mode": "default", "render_sides": "front",
                "source": "data:image/png;base64," + base64.b64encode(texture).decode("ascii")}]}
        OUTPUT.mkdir(parents=True, exist_ok=True)
        (OUTPUT / (self.name + ".png")).write_bytes(texture)
        SOURCES.mkdir(parents=True, exist_ok=True)
        (SOURCES / (self.name + "_painted.png")).write_bytes(texture)
        (OUTPUT / (self.name + ".bbmodel")).write_text(json.dumps(model, indent=1) + "\n", encoding="utf-8")
        print(f"{self.name}: {len(elements)} cubes, {len(self.groups)} bones, {len(self.animations)} animations")


# ---- animation helpers -------------------------------------------------------------------

def ease(x):
    x = max(0.0, min(1.0, x))
    return x * x * (3 - 2 * x)


def keys(points):
    """Smooth piecewise curve through [(time, value), ...]."""
    def at(t):
        if t <= points[0][0]:
            return points[0][1]
        for (t0, v0), (t1, v1) in zip(points, points[1:]):
            if t <= t1:
                return v0 + (v1 - v0) * (ease((t - t0) / (t1 - t0)) if t1 > t0 else 1)
        return points[-1][1]
    return at


def wave(period, amount, phase=0.0):
    return lambda t: amount * math.sin(2 * math.pi * (t / period + phase))


def vec(x=lambda t: 0.0, y=lambda t: 0.0, z=lambda t: 0.0):
    return lambda t: (x(t), y(t), z(t))


def uniform(s):
    return lambda t: (s(t), s(t), s(t))


def drip(m, name, bone, x, y0, y1, z):
    """A hanging acid strand: one pixel wide, whole pixels long, glowing."""
    m.cube(name, [x, y0, z], [x + 1, y1, z + 1], bone, tone="acid",
           art={"*": drip_strand, "up": fill("G"), "down": fill("g")})


# ---- Slime acido (crawler slot, spider base 1.4 x 0.9) ----------------------------------
# A cube of glossy acid goo you can see into: a dark core full of bubbles, two eyes, a mouth, and goo dripping off
# its lower edges. It hops instead of walking and leaves puddles behind (plugin side).

def shell_face(cv, face, rng):
    """Contiguous pools and uneven menisci give the gel depth at gameplay scale."""
    for y in range(cv.h):
        for x in range(cv.w):
            rim = min(x, cv.w - 1 - x, y, cv.h - 1 - y)
            if face == "down":
                material = "x"
            elif face == "up":
                material = "S" if rim == 0 else "s"
            else:
                # The top lip reflects the sky; the denser liquid undulates below it.
                level = cv.h * .62 + math.sin(x * .46) * cv.h * .10
                material = "e" if y < level else "s"
                if y == 0 or (x == 0 and y < cv.h // 2):
                    material = "S"
                elif y >= cv.h - 2 or x == cv.w - 1:
                    material = "x"
            cv.put(x, y, material)
    if face != "down":
        stamp(["SwS", "S.."], 1, 1)(cv, face, rng)
    if face in ("west", "east", "south") and cv.w >= 8:
        stamp([".Ss.", "Sees", "Sees", ".ss."], 6, 3)(cv, face, rng)
        stamp(["Ss", "ss"], 2, 7)(cv, face, rng)


def core_face(cv, face, rng):
    """A bull's-eye of suspended acid surrounded by dark sediment."""
    for y in range(cv.h):
        for x in range(cv.w):
            depth = abs(2 * x + 1 - cv.w) + abs(2 * y + 1 - cv.h)
            key = "G" if depth <= 3 else "g" if depth <= 6 else "h" if depth <= 10 else "v"
            cv.put(x, y, key)


def crawler():
    m = Model("toxic_mob", "Crawler", [0, 0, 0])
    m.bone("Body", "Crawler", [0, 0, 0])
    m.bone("AcidGlow", "Body", [0, 5, 0])
    m.bone("HeadGlow", "Body", [0, 7, -7])
    m.bone("Bubbles", "AcidGlow", [0, 3, 0])

    m.cube("ShellBody", [-7, 0, -7], [7, 12, 7], "Body", tone=None, art={"*": shell_face})
    m.cube("SacCore", [-4, 2, -4], [4, 9, 4], "AcidGlow", tone=None, art={"*": core_face})
    # Two trapped bubbles break the top contour; their meniscus is visible even in silhouette.
    for i, (x, y, z, size) in enumerate(((-5, 11, 0, 4), (1, 11, 3, 3), (2, 11, -4, 2))):
        m.cube(f"SurfaceBubble{i}", [x, y, z], [x + size, y + size, z + size], "Body",
               tone=None, art={"*": shell_face})
    # Face on the front (north): two eyes with pupils and a little mouth, all inside the goo.
    for name, x0 in (("EyeLeft", -5), ("EyeRight", 2)):
        m.cube(name, [x0, 6, -7.4], [x0 + 3, 9, -7.1], "HeadGlow", tone=None,
               art={"north": ["vkk", "kGk", "kkv"], "*": fill("k")})
        m.cube(name + "Glint", [x0 + 1, 8, -7.6], [x0 + 2, 9, -7.4], "HeadGlow", tone=None, art={"*": fill("w")})
    m.cube("Mouth", [-2, 3, -7.4], [2, 5, -7.1], "HeadGlow", tone=None,
           art={"north": ["vkkv", ".hh."], "*": fill("v")})
    # Bubbles floating inside.
    for i, (x, y, z) in enumerate(((-3, 3, -2), (2, 5, 1), (-1, 7, 3), (3, 2, -3), (-4, 6, 2), (1, 9, -1))):
        m.cube(f"Bubble{i}", [x, y, z], [x + 1, y + 1, z + 1], "Bubbles", tone=None, art={"*": fill("G")})
    # Goo hanging off the lower edges and a puddle ring around the base.
    for i, (x, z, length) in enumerate(((-7, -7, 2), (6, -7, 3), (-7, 6, 3), (6, 6, 2), (-2, -7, 2), (3, 6, 2))):
        m.cube(f"EdgeDrip{i}", [x, 0, z], [x + 1, length, z + 1], "AcidGlow", tone="acid",
               art={"*": drip_strand, "up": fill("G"), "down": fill("g")})
    m.cube("PuddleRing", [-9, 0, -9], [9, 0.5, 9], "Body", tone=None, texdims=(18, 1, 18), art={
        "up": [ring_paint], "down": [ring_paint]})
    for i, (x, z) in enumerate(((-8, 0), (7, -3), (0, 7), (-3, -8))):
        m.cube(f"PuddleBlob{i}", [x, 0, z], [x + 2, 0.6, z + 2], "Body", tone=None, texdims=(2, 1, 2), art={"*": fill("s")})

    m.animation("idle", 1.6, "loop", {
        "Body": {"scale": vec(lambda t: 1 - 0.025 * math.sin(2 * math.pi * t / 1.6),
                              lambda t: 1 + 0.05 * math.sin(2 * math.pi * t / 1.6),
                              lambda t: 1 - 0.025 * math.sin(2 * math.pi * t / 1.6))},
        "Bubbles": {"position": vec(y=lambda t: (t / 1.6) * 2.0)},
        "HeadGlow": {"position": vec(y=wave(1.6, 0.15))},
    })
    # Hop: squash, spring up stretched, land squashed.
    hop_y = keys([(0, 0), (0.15, 0), (0.45, 3.2), (0.7, 0), (0.8, 0)])
    m.animation("walk", 0.8, "loop", {
        "Crawler": {"position": vec(y=hop_y)},
        "Body": {"scale": vec(keys([(0, 1.12), (0.15, 1.14), (0.35, 0.9), (0.6, 0.95), (0.72, 1.16), (0.8, 1.12)]),
                              keys([(0, 0.82), (0.15, 0.78), (0.35, 1.15), (0.6, 1.08), (0.72, 0.8), (0.8, 0.82)]),
                              keys([(0, 1.12), (0.15, 1.14), (0.35, 0.9), (0.6, 0.95), (0.72, 1.16), (0.8, 1.12)]))},
        "Bubbles": {"position": vec(y=keys([(0, 0), (0.45, -1.2), (0.8, 0)]))},
    })
    m.animation("attack", 0.6, "once", {
        "Body": {"scale": vec(keys([(0, 1), (0.2, 1.15), (0.35, 0.85), (0.6, 1)]),
                              keys([(0, 1), (0.2, 0.8), (0.35, 1.2), (0.6, 1)]),
                              keys([(0, 1), (0.2, 1.15), (0.35, 1.25), (0.6, 1)]))},
        "Crawler": {"position": vec(z=keys([(0, 0), (0.2, 1), (0.35, -4), (0.6, 0)]))},
    })
    m.animation("lunge", 0.9, "once", {
        "Crawler": {"position": vec(y=keys([(0, 0), (0.3, -0.5), (0.55, 5), (0.8, 0), (0.9, 0)]),
                                    z=keys([(0, 0), (0.3, 1.5), (0.8, -10), (0.9, -10)]))},
        "Body": {"scale": vec(keys([(0, 1), (0.3, 1.2), (0.5, 0.85), (0.8, 1.25), (0.9, 1)]),
                              keys([(0, 1), (0.3, 0.7), (0.5, 1.25), (0.8, 0.75), (0.9, 1)]),
                              keys([(0, 1), (0.3, 1.2), (0.5, 1.3), (0.8, 1.25), (0.9, 1)]))},
    })
    m.animation("hurt", 0.35, "once", {
        "Body": {"scale": vec(keys([(0, 1), (0.08, 1.18), (0.2, 0.92), (0.35, 1)]),
                              keys([(0, 1), (0.08, 0.78), (0.2, 1.1), (0.35, 1)]),
                              keys([(0, 1), (0.08, 1.18), (0.2, 0.92), (0.35, 1)]))},
    })
    # Spawn: it wells up out of the ground as a flat blob and springs into shape.
    m.animation("spawn", 1.0, "once", {
        "Crawler": {"position": vec(y=keys([(0, -12), (0.6, 0.5), (1.0, 0)]))},
        "Body": {"scale": vec(keys([(0, 1.6), (0.6, 0.9), (0.85, 1.05), (1.0, 1)]),
                              keys([(0, 0.05), (0.6, 1.15), (0.85, 0.95), (1.0, 1)]),
                              keys([(0, 1.6), (0.6, 0.9), (0.85, 1.05), (1.0, 1)]))},
    })
    m.animation("melt", 1.6, "once", {
        "Crawler": {"scale": vec(keys([(0, 1), (1.6, 1.7)]), keys([(0, 1), (0.6, 0.6), (1.6, 0.05)]),
                                 keys([(0, 1), (1.6, 1.7)]))},
        "HeadGlow": {"position": vec(y=keys([(0, 0), (1.6, -6)]))},
    })
    return m


def ring_paint(cv, face, rng):
    """The goo puddle under the slime: a soft ring, transparent in the middle (under the body)."""
    cx, cy = cv.w / 2 - 0.5, cv.h / 2 - 0.5
    for y in range(cv.h):
        for x in range(cv.w):
            d = math.hypot(x - cx, y - cy)
            if 6.5 <= d <= 9:
                cv.put(x, y, "S" if d > 8.25 and x < cx else "x")


# ---- Zombi corroido (brute slot, husk base 0.6 x 1.95) ------------------------------------
# A zombie the rain ate through: oxidised skin, rags, burns that show bone, a rusted iron pauldron still strapped
# to one shoulder, glowing eyes and acid dripping from its hands. Its blow corrodes armour (plugin side).

def burns(n):
    """Acid burns: a ring of neon around exposed bone."""
    def op(cv, face, rng):
        for _ in range(n):
            if cv.w < 3 or cv.h < 3:
                return
            x, y = int(rng.integers(0, cv.w - 2)), int(rng.integers(0, cv.h - 2))
            cv.put(x + 1, y + 1, "b")
            for px, py in ((x, y + 1), (x + 2, y + 1), (x + 1, y), (x + 1, y + 2)):
                cv.put(px, py, "g")
            cv.put(x, y, "h")
    return op


def brute():
    m = Model("toxic_brute", "Brute", [0, 0, 0])
    m.bone("LegLeft", "Brute", [-2, 12, 0])
    m.bone("LegRight", "Brute", [2, 12, 0])
    m.bone("Torso", "Brute", [0, 12, 0])
    m.bone("AcidGlow", "Torso", [0, 12, 0])
    m.bone("Head", "Torso", [0, 24, 0])
    m.bone("HeadGlow", "Head", [0, 24, 0])
    m.bone("Jaw", "Head", [0, 26, -2])
    m.bone("ArmLeft", "Torso", [-6, 22, 0], rotation=(80, 0, 0))
    m.bone("ArmRight", "Torso", [6, 22, 0], rotation=(85, 0, 0))
    m.bone("ArmGlow", "ArmRight", [6, 22, 0])

    # Legs 4x12x4: rotting skin, torn dark rags to the knee.
    for sign, leg in ((-1, "LegLeft"), (1, "LegRight")):
        lo, hi = sorted((0, sign * 4))
        m.cube(leg + "Shin", [lo, 0, -2], [hi, 7, 2], leg, tone="zskin", share="shin",
               art={"east": [burns(1)], "down": fill("d")})
        m.cube(leg + "Rags", [lo, 7, -2], [hi, 12, 2], leg, tone="rags", share="rags",
               art={"north": [rows_op(["rrRr", "rRrr", "Rrrr", "r.rR", "...r"])]})
    # Torso 8x12x4: rags with a burned hole in the chest that shows ribs and glows.
    m.cube("Chest", [-4, 12, -2], [4, 24, 2], "Torso", tone="rags", art={
        "north": [stamp(["ppBBbr", "rkkkBd", "bBBkkd", "kvgGbk", "bbBkdk", "kdkbkk"], 1, 2)],
        "south": [stamp(["rBbrr", "pkbrr", "ppkBr", "prkkp", "ppbkr"], 1, 2)]})
    m.over("ChestGlow", "Chest", "AcidGlow", {
        "north": [poly([(3, 7), (3, 9), (2, 11)]), poly([(5, 8), (6, 10), (6, 11)])],
        "south": [poly([(2, 0), (2, 4), (3, 7)])]})
    # Rusted iron pauldron on the left shoulder, eaten through.
    m.cube("Pauldron", [-9, 21, -3], [-3, 25, 3], "Torso", tone="rust",
           art={"*": [burns(1)], "up": [rows_op(["iiiiii", "iooiOi", "iOooii", "iioOii", "iOiioi", "iiiiii"])]})
    # Eroded plates hang outside one shoulder. Brass rims and chips show the layers at a distance.
    m.cube("ShoulderSkirt", [-9.5, 19, -2.5], [-7.5, 22, 2.5], "Torso", tone="rust",
           art={"west": ["iYYio", "oOooO", "OOoOm"]})
    m.cube("ShoulderRidge", [-8, 24, -2], [-4, 26, 2], "Torso", tone="rust",
           art={"north": ["YoiY", "OooO"], "up": ["iiii", "iOOo", "ioOo", "YYio"]})
    # A sunken eye, a leaking socket and exposed jaw distinguish the corroded side.
    m.cube("HeadShell", [-4, 24, -4], [4, 32, 4], "Head", tone="zskin", art={
        "north": [rows_op(["zZZzzmmz", "ZZzzzdBb", "ZddzkBBd", "zkkzkdkb", "zzZBkkkb", "zzBbbkBd",
                           "zZbkkbbk", "zzdkdkdk"])],
        "up": [stamp(["..dd.", ".kbBb", "dBkBb", ".dkb."], 3, 1)],
        "west": [stamp(["zdBk", "Bkkk", "bkBB", "zBkb"], 1, 2)]})
    m.over("HeadEyes", "HeadShell", "HeadGlow", {
        "north": ["........", "........", ".....h..", ".Gg..wG.", "......g.", "......h.", "........", "........"]})
    m.cube("Jaw", [-3, 24, -4.6], [3, 26, -4], "Jaw", tone=None,
           art={"north": ["BkbbkB", "dbkdbk"], "*": fill("k")})
    # Arms 4x12x4 held forward; the right hand drips acid.
    m.cube("ArmLeftLimb", [-8, 10, -2], [-4, 22, 2], "ArmLeft", tone="zskin", art={
        "west": [burns(1)], "down": fill("z")})
    m.cube("ArmRightLimb", [4, 10, -2], [8, 22, 2], "ArmRight", tone="zskin", art={
        "down": fill("z")})
    m.over("ArmRightBurn", "ArmRightLimb", "ArmGlow", {"east": [cracks(1, 3, 5)], "down": [spots(1)]})
    drip(m, "HandDripA", "ArmGlow", 5, 7, 10, -1)
    drip(m, "HandDripB", "ArmGlow", 7, 8, 10, 1)
    drip(m, "ChestDrip", "AcidGlow", 1, 9, 12, -2)

    m.animation("idle", 2.4, "loop", {
        "Torso": {"rotation": vec(z=wave(2.4, 1.5))},
        "ArmLeft": {"rotation": vec(x=wave(2.4, 4), z=wave(2.4, 2, 0.3))},
        "ArmRight": {"rotation": vec(x=wave(2.4, 4, 0.5), z=wave(2.4, -2, 0.2))},
        "Head": {"rotation": vec(y=wave(2.4, 8), z=wave(2.4, 3, 0.25))},
        "Jaw": {"rotation": vec(x=lambda t: -6 * max(0, math.sin(2 * math.pi * t / 2.4)))},
        "AcidGlow": {"scale": uniform(lambda t: 1 + 0.01 * (1 + math.sin(2 * math.pi * t / 1.2)))},
    })
    m.animation("walk", 1.1, "loop", {
        "Brute": {"position": vec(y=lambda t: 0.3 * abs(math.sin(2 * math.pi * t / 1.1)))},
        "Torso": {"rotation": vec(z=wave(1.1, 3), y=wave(1.1, 5))},
        "LegLeft": {"rotation": vec(x=wave(1.1, 28))},
        "LegRight": {"rotation": vec(x=wave(1.1, 28, 0.5))},
        "ArmLeft": {"rotation": vec(x=wave(1.1, 6, 0.5))},
        "ArmRight": {"rotation": vec(x=wave(1.1, 6))},
        "Head": {"rotation": vec(z=wave(1.1, 4))},
    })
    m.animation("attack", 0.6, "once", {
        "ArmRight": {"rotation": vec(x=keys([(0, 0), (0.2, 45), (0.35, -30), (0.6, 0)]))},
        "ArmLeft": {"rotation": vec(x=keys([(0, 0), (0.25, 30), (0.4, -20), (0.6, 0)]))},
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.2, -6), (0.35, 10), (0.6, 0)]))},
        "Jaw": {"rotation": vec(x=keys([(0, 0), (0.2, -18), (0.4, -4), (0.6, 0)]))},
    })
    m.animation("hurt", 0.35, "once", {
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.1, -10), (0.35, 0)]), z=keys([(0, 0), (0.1, 5), (0.35, 0)]))},
        "Head": {"rotation": vec(x=keys([(0, 0), (0.1, -15), (0.35, 0)]))},
    })
    # Slam: both arms up (the warning), smash down, recover. Matches windup-ticks 12.
    m.animation("slam", 1.2, "once", {
        "Brute": {"position": vec(y=keys([(0, 0), (0.55, 0.8), (0.68, -1.2), (0.9, -0.6), (1.2, 0)]))},
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.55, -14), (0.68, 20), (0.9, 16), (1.2, 0)]))},
        "ArmLeft": {"rotation": vec(x=keys([(0, 0), (0.55, 85), (0.68, -45), (0.9, -35), (1.2, 0)]))},
        "ArmRight": {"rotation": vec(x=keys([(0, 0), (0.55, 85), (0.68, -45), (0.9, -35), (1.2, 0)]))},
        "Jaw": {"rotation": vec(x=keys([(0, 0), (0.5, -25), (0.7, -8), (1.2, 0)]))},
        "AcidGlow": {"scale": uniform(keys([(0, 1), (0.55, 1.06), (0.7, 1.0), (1.2, 1)]))},
    })
    m.animation("spawn", 1.2, "once", {
        "Brute": {"position": vec(y=keys([(0, -30), (0.9, 0.6), (1.2, 0)]))},
        "Torso": {"rotation": vec(x=keys([(0, 25), (0.9, -5), (1.2, 0)]))},
        "ArmLeft": {"rotation": vec(x=keys([(0, 70), (0.7, 30), (1.2, 0)]))},
        "ArmRight": {"rotation": vec(x=keys([(0, 80), (0.8, 20), (1.2, 0)]))},
    })
    m.animation("melt", 1.6, "once", {
        "Brute": {"position": vec(y=keys([(0, 0), (0.6, -2), (1.6, -10)])),
                  "scale": vec(keys([(0, 1), (1.6, 1.4)]), keys([(0, 1), (0.5, 0.9), (1.6, 0.1)]),
                               keys([(0, 1), (1.6, 1.4)]))},
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.8, 25), (1.6, 40)]))},
        "Head": {"rotation": vec(x=keys([(0, 0), (1.0, 30), (1.6, 40)]))},
        "ArmLeft": {"rotation": vec(z=keys([(0, 0), (1.6, -30)]))},
        "ArmRight": {"rotation": vec(z=keys([(0, 0), (1.6, 30)]))},
    })
    return m


# ---- Escupidor (spitter, bogged base 0.6 x 2) ---------------------------------------------
# A slender, blue-green marsh creature with flared gills, a long snout and a luminous throat sac that
# swells before it spits (plugin side: the spit leaves a puddle).

def spitter():
    m = Model("toxic_spitter", "Spitter", [0, 0, 0])
    m.bone("LegLeft", "Spitter", [-2, 12, 0])
    m.bone("LegRight", "Spitter", [2, 12, 0])
    m.bone("Torso", "Spitter", [0, 12, 0], rotation=(-18, 0, 0))
    m.bone("AcidGlow", "Torso", [0, 12, 0])
    m.bone("Head", "Torso", [0, 23, -2])
    m.bone("HeadGlow", "Head", [0, 23, -2])
    m.bone("Jaw", "Head", [0, 23, -6])
    m.bone("Throat", "Head", [0, 21, -5])
    m.bone("ThroatGlow", "Throat", [0, 21, -5])
    m.bone("ArmLeft", "Torso", [-4, 22, -1])
    m.bone("ArmRight", "Torso", [4, 22, -1])

    # Thin digitigrade-looking legs 2x12x2 with knobbly knees.
    for sign, leg in ((-1, "LegLeft"), (1, "LegRight")):
        lo, hi = sorted((sign * 1, sign * 3))
        m.cube(leg + "Limb", [lo, 0, -1], [hi, 12, 1], leg, tone="marsh_hide", share="leg",
               art={"north": [pix({(0, 5): "p", (1, 6): "p"})]})
        m.cube(leg + "Knee", [lo - 0.5, 5, -1.5], [hi + 0.5, 7, 1.5], leg, tone="marsh_hide", share="knee",
               art={"*": [pix({(1, 0): "P"})]})
    # Hunched torso 8x11x4 with a ridge of acid nodes down the back.
    m.cube("Torso", [-4, 12, -2], [4, 23, 2], "Torso", tone="marsh_hide", art={
        "north": [rows_op(["pPpppPpp", "pppppppp", "pkpkpkpp", "pppppppp"], 0, 1, exact=False)],
        "south": [pix({(3, 2): "h", (4, 5): "h", (3, 8): "h"})]})
    for i, y in enumerate((14, 17, 20)):
        m.cube(f"BackNode{i}", [-1, y, 2], [1, y + 2, 3], "AcidGlow", tone="acid", share="node",
               art={"*": ["gG", "hg"]})
    # Swept spines and a splayed gill on each cheek frame the pumping throat.
    for i, (y, reach) in enumerate(((15, 3), (18, 4), (21, 5))):
        m.cube(f"DorsalSpine{i}", [-.75, y, 1], [.75, y + 2, 2 + reach], "Torso",
               tone="marsh_hide", axis="x", angle=-22.5, art={"up": [hline(0, "f")]})
    for sign in (-1, 1):
        x0, x1 = sorted((sign * 2, sign * 4))
        m.cube(f"GillFin{sign}", [x0, 24, -2], [x1, 30, 1], "Head",
               axis="z", angle=-sign * 22.5, origin=[sign * 2.5, 24, -1], tone="marsh_hide",
               art={"north": ["ff", "Pf", "PP", "pg", "pP", "pp"],
                    "east": ["fff", "PPf", "pPP", "phP", "pgg", "ppP"],
                    "west": ["fff", "fPP", "PPp", "Php", "ggp", "Ppp"]})
    # Head: long snout with a tube mouth, sunk eyes.
    m.cube("HeadShell", [-3, 23, -5], [3, 29, 1], "Head", tone="marsh_hide", art={
        "north": [rows_op(["PffPPf", "PkppkP", "mkkkkm", "PppppP", "fPppPf", "pPPPPp"])]})
    m.over("HeadEyes", "HeadShell", "HeadGlow", {"north": ["......", ".g..g.", "......", "......", "......", "......"]})
    m.cube("Snout", [-2, 23, -9], [2, 26, -5], "Jaw", tone="marsh_hide", art={
        "north": [rows_op(["fPPf", "Pkdh", "pkgh"])], "up": [pix({(1, 1): "P"})]})
    m.cube("SnoutTip", [-1, 23.5, -10], [1, 25.5, -9], "Jaw", tone=None, art={"*": fill("h"), "north": ["Gh", "gk"]})
    # The acid sac under the jaw: translucent goo around a bright core.
    m.cube("SacShell", [-3, 18, -9], [3, 23, -4], "Throat", tone=None, art={
        "*": shell_face, "north": ["PxhhxP", "xGggGx", "gGwGgg", "xGggGx", "pxggxp"],
        "east": ["PpxhP", "hggGh", "GggGx", "ghGgx", "xhhhP"],
        "west": ["PhxpP", "hGggh", "xGggG", "xgGhg", "Phhhx"]})
    m.cube("SacCore", [-1.5, 19, -7.5], [1.5, 22, -5.5], "ThroatGlow", tone="acid", texdims=(3, 3, 2),
           art={"*": [pix({(1, 1): "w"})]})
    # Long thin arms 2x13x2 ending in hooked fingers.
    for sign, arm in ((-1, "ArmLeft"), (1, "ArmRight")):
        lo, hi = sorted((sign * 4, sign * 6))
        m.cube(arm + "Limb", [lo, 9, -2], [hi, 22, 0], arm, tone="marsh_hide", share="arm",
               art={"north": [pix({(0, 6): "P"})]})
        m.cube(arm + "Hook", [lo, 7, -3], [hi, 9, -1], arm, tone="grey", share="hook", art={"*": ["bb", "b."]})
        m.cube(arm + "Claw", [lo, 7, -4], [hi, 8, -2], arm, tone="bone", share="claw")
    drip(m, "SacDripA", "ThroatGlow", -1, 16, 18, -6)
    drip(m, "SacDripB", "ThroatGlow", 1, 15, 18, -8)
    drip(m, "SnoutDrip", "ThroatGlow", 0, 21, 23, -10)

    m.animation("idle", 2.0, "loop", {
        "Throat": {"scale": uniform(lambda t: 1 + 0.06 * (1 + math.sin(2 * math.pi * t / 1.0)) / 2)},
        "ThroatGlow": {"scale": uniform(lambda t: 1 + 0.08 * (1 + math.sin(2 * math.pi * t / 1.0)) / 2)},
        "Torso": {"rotation": vec(x=wave(2.0, 2))},
        "Head": {"rotation": vec(y=wave(2.0, 10), x=wave(2.0, 3, 0.25))},
        "ArmLeft": {"rotation": vec(x=wave(2.0, 5))},
        "ArmRight": {"rotation": vec(x=wave(2.0, 5, 0.5))},
    })
    m.animation("walk", 0.9, "loop", {
        "Spitter": {"position": vec(y=lambda t: 0.35 * abs(math.sin(2 * math.pi * t / 0.9)))},
        "LegLeft": {"rotation": vec(x=wave(0.9, 32))},
        "LegRight": {"rotation": vec(x=wave(0.9, 32, 0.5))},
        "ArmLeft": {"rotation": vec(x=wave(0.9, 24, 0.5))},
        "ArmRight": {"rotation": vec(x=wave(0.9, 24))},
        "Head": {"rotation": vec(x=wave(0.9, 5))},
    })
    m.animation("attack", 0.6, "once", {
        "ArmRight": {"rotation": vec(x=keys([(0, 0), (0.2, -70), (0.35, 20), (0.6, 0)]))},
        "ArmLeft": {"rotation": vec(x=keys([(0, 0), (0.25, -50), (0.4, 15), (0.6, 0)]))},
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.2, -6), (0.35, 12), (0.6, 0)]))},
    })
    # Spit: the sac swells (the warning), the head snaps forward and the jaw opens.
    m.animation("spit", 1.0, "once", {
        "Throat": {"scale": uniform(keys([(0, 1), (0.4, 1.5), (0.55, 1.55), (0.65, 0.8), (1.0, 1)]))},
        "ThroatGlow": {"scale": uniform(keys([(0, 1), (0.4, 1.6), (0.55, 1.7), (0.65, 0.7), (1.0, 1)]))},
        "Head": {"rotation": vec(x=keys([(0, 0), (0.55, -18), (0.65, 16), (0.85, 6), (1.0, 0)]))},
        "Jaw": {"rotation": vec(x=keys([(0, 0), (0.55, 0), (0.65, 25), (0.85, 8), (1.0, 0)]))},
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.55, -8), (0.65, 10), (1.0, 0)]))},
    })
    m.animation("hurt", 0.35, "once", {
        "Torso": {"rotation": vec(x=keys([(0, 0), (0.1, -10), (0.35, 0)]))},
        "Throat": {"scale": uniform(keys([(0, 1), (0.1, 1.2), (0.35, 1)]))},
    })
    m.animation("spawn", 1.1, "once", {
        "Spitter": {"position": vec(y=keys([(0, -32), (0.8, 0.5), (1.1, 0)]))},
        "Head": {"rotation": vec(x=keys([(0, 30), (0.9, -8), (1.1, 0)]))},
        "ArmLeft": {"rotation": vec(x=keys([(0, -150), (0.7, -60), (1.1, 0)]))},
        "ArmRight": {"rotation": vec(x=keys([(0, -150), (0.75, -50), (1.1, 0)]))},
    })
    m.animation("melt", 1.6, "once", {
        "Spitter": {"position": vec(y=keys([(0, 0), (0.6, -2.5), (1.6, -11)])),
                    "scale": vec(keys([(0, 1), (1.6, 1.4)]), keys([(0, 1), (0.5, 0.9), (1.6, 0.1)]),
                                 keys([(0, 1), (1.6, 1.4)]))},
        "Throat": {"scale": uniform(keys([(0, 1), (0.4, 1.5), (0.7, 0.8), (1.6, 0.6)]))},
        "Torso": {"rotation": vec(x=keys([(0, 0), (1.0, 30), (1.6, 45)]))},
        "Head": {"rotation": vec(x=keys([(0, 0), (1.6, 30)]))},
        "ArmLeft": {"rotation": vec(z=keys([(0, 0), (1.6, -40)]))},
        "ArmRight": {"rotation": vec(z=keys([(0, 0), (1.6, 40)]))},
    })
    return m


if __name__ == "__main__":
    for asset in (crawler(), brute(), spitter()):
        asset.save()
