#!/usr/bin/env python3
"""Maps every item of a Minecraft 26.2 client jar to the textures its inventory icon uses, for the tideframe-ui panels.

The jar is read in memory; nothing from it is extracted or copied. The output only names textures
(minecraft:<path>.png) that the client draws from its own files.

    python tools/extract_panel_icons.py [client.jar] [output.tsv]

Output columns: item, kind, ink, frames, textures, flags, tints.
- kind "cube": three textures (top, left, right) placed on the inventory's block projection; "flat": the sprite's
  layers, bottom first (a potion is its liquid and then the bottle).
- ink: painted columns of each texture (rightmost painted column + 1, in 16 px), one number when they are all the
  same. The game advances a font glyph by its own ink, so each layer or face needs its own (an anvil's top is 13).
- frames: animation frames stacked in each texture (the first is drawn), one per texture.
- flags: "a" for an approximation (a 3D block model that is not a full cube, or a special model drawn from its
  particle texture).
- tints: one per texture, the colour the game multiplies it by: "-" none, "c" and six hex digits a fixed colour (leaves,
  and grass measured at the inventory's own climate), or a kind the item's own data decides, with the game's default:
  "d" dyed (leather), "p" potion, "f" firework star, "m" map.
"""
import json
import os
import struct
import sys
import zipfile
import zlib

DEFAULT_JAR = os.path.join(os.environ.get("APPDATA", ""), ".minecraft", "versions", "26.2", "26.2.jar")
DEFAULT_OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "resources",
                           "panel-item-icons.tsv")
ITEMS = "assets/minecraft/items/"
# Special (engine drawn) models whose particle texture reads as the item; the others have no fitting icon.
SPECIAL_FROM_PARTICLE = ("chest", "trapped_chest", "ender_chest", "shulker_box", "_shulker_box")


def ref(value):
    ns, _, path = value.partition(":") if ":" in value else ("minecraft", "", value)
    return ns, path


class Jar:
    def __init__(self, path):
        self.zip = zipfile.ZipFile(path)
        self.names = set(self.zip.namelist())
        self.models = {}
        self.inks = {}
        self.colormap = None

    def json(self, name):
        return json.loads(self.zip.read(name).decode("utf-8"))

    def model(self, value):
        ns, path = ref(value)
        if path.startswith("builtin/"):
            return None
        key = f"assets/{ns}/models/{path}.json"
        if key not in self.models:
            self.models[key] = self.json(key) if key in self.names else None
        return self.models[key]

    def chain(self, value):
        """The model and its parents, child first, with the name of each."""
        result, seen = [], set()
        while value and len(result) < 12:
            ns, path = ref(value)
            name = f"{ns}:{path}"
            if name in seen:
                break
            seen.add(name)
            model = self.model(value)
            if model is None:
                break
            result.append((path, model))
            value = model.get("parent")
        return result

    def texture_png(self, texture):
        ns, path = ref(texture)
        return f"assets/{ns}/textures/{path}.png"

    def grass(self, temperature, downfall):
        """The grass colour map at a climate, read as the game does (GrassColor.get)."""
        if self.colormap is None:
            self.colormap = decode(self.zip.read("assets/minecraft/textures/colormap/grass.png"))
        width, height, _, rgba = self.colormap
        temperature = min(1.0, max(0.0, temperature))
        downfall = min(1.0, max(0.0, downfall)) * temperature
        x, y = int((1.0 - temperature) * 255.0), int((1.0 - downfall) * 255.0)
        r, g, b, _ = rgba(min(x, width - 1), min(y, height - 1))
        return r << 16 | g << 8 | b

    def size_and_ink(self, texture):
        name = self.texture_png(texture)
        if name not in self.inks:
            self.inks[name] = png_ink(self.zip.read(name)) if name in self.names else None
        return self.inks[name]


def png_ink(data):
    """(width, height, rightmost painted column + 1 of the first square frame) of a PNG."""
    width, height, frame, rgba = decode(data, square=True)
    ink = 0
    for y in range(frame):
        for x in range(frame):
            if rgba(x, y)[3]:
                ink = max(ink, x + 1)
    scale = 16 / frame
    return width, height, min(16, round(ink * scale))


def decode(data, square=False):
    """(width, height, rows decoded, rgba(x, y)) of a PNG: every row, or only its first square frame."""
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG")
    pos, idat, palette_alpha, palette, transparent = 8, b"", None, b"", None
    width = height = depth = colour = None
    while pos < len(data):
        length, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + length]
        if kind == b"IHDR":
            width, height, depth, colour, _, _, interlace = struct.unpack(">IIBBBBB", body)
            if interlace:
                raise ValueError("interlaced PNG")
        elif kind == b"tRNS" and colour == 3:
            palette_alpha = body
        elif kind == b"tRNS" and colour in (0, 2):
            # Grey or RGB images name one transparent colour, which the game (stb_image) honours.
            transparent = struct.unpack(">%dH" % (len(body) // 2), body)
        elif kind == b"PLTE":
            palette = body
        elif kind == b"IDAT":
            idat += body
        pos += length + 12
    channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[colour]
    bits = channels * depth
    stride = (width * bits + 7) // 8
    bpp = max(1, bits // 8)
    raw = zlib.decompress(idat)
    rows, previous = [], bytearray(stride)
    frame = min(width, height) if square else height
    for y in range(frame):
        start = y * (stride + 1)
        method, line = raw[start], bytearray(raw[start + 1:start + 1 + stride])
        for i in range(stride):
            left = line[i - bpp] if i >= bpp else 0
            up = previous[i]
            corner = previous[i - bpp] if i >= bpp else 0
            if method == 1:
                line[i] = (line[i] + left) & 255
            elif method == 2:
                line[i] = (line[i] + up) & 255
            elif method == 3:
                line[i] = (line[i] + (left + up) // 2) & 255
            elif method == 4:
                p = left + up - corner
                pa, pb, pc = abs(p - left), abs(p - up), abs(p - corner)
                line[i] = (line[i] + (left if pa <= pb and pa <= pc else up if pb <= pc else corner)) & 255
        rows.append(line)
        previous = line
    step = 1 if depth == 8 else 2

    def sample(line, x, c):
        if depth < 8:
            bit = x * depth
            return (line[bit // 8] >> (8 - depth - bit % 8)) & ((1 << depth) - 1)
        i = (x * channels + c) * step
        return line[i] if depth == 8 else line[i] << 8 | line[i + 1]

    def eight(value):
        return value * 255 // ((1 << depth) - 1) if depth < 8 else value if depth == 8 else value >> 8

    def rgba(x, y):
        line = rows[y]
        if colour == 3:
            index = sample(line, x, 0)
            alpha = palette_alpha[index] if palette_alpha and index < len(palette_alpha) else 255
            return tuple(palette[index * 3:index * 3 + 3]) + (alpha,)
        raw = tuple(sample(line, x, c) for c in range(channels))
        values = [eight(value) for value in raw]
        alpha = 0 if transparent is not None and raw == transparent else 255
        if colour == 6:
            return tuple(values)
        if colour == 2:
            return tuple(values) + (alpha,)
        if colour == 4:
            return (values[0],) * 3 + (values[1],)
        return (values[0],) * 3 + (alpha,)

    return width, height, frame, rgba


def find(node, pick, depth=0):
    if not isinstance(node, (dict, list)) or depth > 64:
        return None
    found = pick(node) if isinstance(node, dict) else None
    if found:
        return found
    children = node if isinstance(node, list) else [node[k] for k in sorted(node, key=lambda k: k != "fallback")]
    for child in children:
        found = find(child, pick, depth + 1)
        if found:
            return found
    return None


def collect(node, pick, found, depth=0):
    """Every value pick returns in the tree, the fallback branch first."""
    if not isinstance(node, (dict, list)) or depth > 64:
        return
    value = pick(node) if isinstance(node, dict) else None
    if value and value not in found:
        found.append(value)
    children = node if isinstance(node, list) else [node[k] for k in sorted(node, key=lambda k: k != "fallback")]
    for child in children:
        collect(child, pick, found, depth + 1)


def has(node, test, depth=0):
    if not isinstance(node, (dict, list)) or depth > 64:
        return False
    if isinstance(node, dict) and test(node):
        return True
    return any(has(child, test, depth + 1) for child in (node.values() if isinstance(node, dict) else node))


def textures_of(chain):
    merged = {}
    for _, model in chain:
        for key, value in (model.get("textures") or {}).items():
            merged.setdefault(key, value)
    return merged


def resolve(value, textures):
    for _ in range(12):
        if isinstance(value, dict):
            value = value.get("sprite")
        if not isinstance(value, str) or not value:
            return None
        if not value.startswith("#"):
            ns, path = ref(value)
            return f"{ns}:{path}"
        value = textures.get(value[1:])
    return None


def first(textures, keys):
    for key in keys:
        found = resolve(textures.get(key), textures) if key in textures else None
        if found:
            return found
    return None


def tint(jar, source):
    """The TSV code of one tint source of an item definition (see the module help)."""
    if not isinstance(source, dict):
        return "-"
    kind = source.get("type", "").removeprefix("minecraft:")
    if kind == "constant":
        rgb = source.get("value", -1) & 0xFFFFFF
        return "-" if rgb == 0xFFFFFF else "c%06x" % rgb
    if kind == "grass":
        return "c%06x" % jar.grass(source.get("temperature", 0.5), source.get("downfall", 1.0))
    code = {"dye": "d", "potion": "p", "firework": "f", "map_color": "m"}.get(kind)
    if code is None or "default" not in source:
        return "-"
    return code + "%06x" % (source["default"] & 0xFFFFFF)


def icon(jar, item, definition):
    root = definition.get("model")
    plain = []
    collect(root, lambda n: (n["model"], json.dumps(n.get("tints") or [])) if n.get("type") == "minecraft:model"
            and isinstance(n.get("model"), str) else None, plain)
    # A plain model anywhere (the trident and spyglass keep one for the inventory) wins over an engine-drawn one.
    special = not plain and has(root, lambda n: n.get("type") == "minecraft:special")
    sources = []
    if plain:
        model_ref, sources = next(((m, t) for m, t in plain if "layer0" in textures_of(jar.chain(m))), plain[0])
        sources = json.loads(sources)
    else:
        model_ref = find(root, lambda n: n.get("base") if isinstance(n.get("base"), str) else None)
    if not model_ref:
        return None
    chain = jar.chain(model_ref)
    if not chain:
        return None
    textures = textures_of(chain)

    def tint_of(index):
        return tint(jar, sources[index]) if isinstance(index, int) and 0 <= index < len(sources) else "-"

    if "layer0" in textures and not special:
        # A generated sprite stacks its layers, bottom first; layer N takes tint N (the liquid of a potion, leather).
        layers = []
        while f"layer{len(layers)}" in textures:
            layer = resolve(textures[f"layer{len(layers)}"], textures)
            if not layer:
                return None
            layers.append(layer)
        return "flat", layers, "", [tint_of(i) for i in range(len(layers))]
    names = [name for name, _ in chain]
    # The first model that defines elements decides the shape: a full cube when that is block/cube.
    shape = next(((name, model) for name, model in chain if "elements" in model), (None, None))
    # The tint of each drawn face (top, left, right) comes from the first element: leaves on every face, grass on top.
    element = (shape[1]["elements"][0].get("faces") or {}) if shape[1] and shape[1]["elements"] else {}
    face_tints = [tint_of((element.get(face) or {}).get("tintindex")) for face in ("up", "east", "north")]
    if shape[0] == "block/cube" and not special:
        faces = [resolve("#up", textures), resolve("#east", textures), resolve("#north", textures)]
        if all(faces):
            return "cube", faces, "", face_tints
    if special:
        if not item.endswith(SPECIAL_FROM_PARTICLE):
            return None
        particle = first(textures, ["particle"])
        return ("cube", [particle] * 3, "a", ["-"] * 3) if particle else None
    # Beds are built from two engine models whose only plain texture is the planks particle: no fitting icon.
    if item.endswith("_bed") or not any(name.startswith("block/") for name in names):
        return None
    main = first(textures, ["all", "side", "texture", "front", "top", "end", "particle", "cross"])
    if not main:
        return None
    top = first(textures, ["top", "end", "all"]) or main
    side = first(textures, ["side", "all"]) or main
    front = first(textures, ["front"]) or side
    return "cube", [top, side, front], "a", face_tints


def main():
    jar_path = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_JAR
    out_path = os.path.abspath(sys.argv[2] if len(sys.argv) > 2 else DEFAULT_OUT)
    jar = Jar(jar_path)
    rows, skipped = [], []
    for name in sorted(n for n in jar.names if n.startswith(ITEMS) and n.endswith(".json")):
        item = name[len(ITEMS):-5]
        found = icon(jar, item, jar.json(name))
        if not found:
            skipped.append(item)
            continue
        kind, textures, flags, tints = found
        sizes = [jar.size_and_ink(t) for t in textures]
        if any(size is None for size in sizes):
            skipped.append(item)
            continue
        if kind == "flat":
            # A layer with nothing painted (the leather chestplate's overlay) adds nothing: drop it.
            keep = [i for i, size in enumerate(sizes) if size[2] > 0]
            if not keep:
                skipped.append(item)
                continue
            textures, tints, sizes = [textures[i] for i in keep], [tints[i] for i in keep], [sizes[i] for i in keep]
        inks = [size[2] for size in sizes]
        frames = ",".join(str(max(1, h // w)) for w, h, _ in sizes)
        ink = str(inks[0]) if len(set(inks)) == 1 else ",".join(str(i) for i in inks)
        rows.append("\t".join([item, kind, ink, frames, ",".join(t.removeprefix("minecraft:")
                                                                      for t in textures), flags, ",".join(tints)]))
    header = [
        "# Item icons of the tideframe-ui panels, measured from the Minecraft 26.2 client jar by",
        "# tools/extract_panel_icons.py. Nothing is copied: the pack names minecraft:<texture>.png and the client draws",
        "# its own file. Columns: item, kind (cube: top,left,right | flat: layers, bottom first), ink, frames, textures,",
        "# flags (a = approximation of a non-cube or special model), tints (- none, c fixed colour, or the item's own",
        "# d dye, p potion, f firework, m map colour, each with the game's default).",
    ]
    with open(out_path, "w", encoding="utf-8", newline="\n") as out:
        out.write("\n".join(header + rows) + "\n")
    cubes = sum(1 for r in rows if "\tcube\t" in r)
    print(f"items: {len(rows)} (cube {cubes}, flat {len(rows) - cubes}); skipped {len(skipped)}: {' '.join(skipped)}")
    print(f"wrote {out_path}")


if __name__ == "__main__":
    main()
