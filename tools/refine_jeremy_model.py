"""Gives Jeremy's robot lights that glow in the dark (deterministic; safe to run again).

The headlights and reflectors of src/main/resources/bettermodel/models/bigcasares_jeremy.bbmodel move into their own
bone, "luces", a child of robot_chasis with the same pivot, so every chassis animation still carries them. The plugin
draws that bone at full brightness (JeremyModelSettings.GLOW_BONES), the way the acid mobs light their eyes.

    python tools/refine_jeremy_model.py
"""
import json
import uuid
from pathlib import Path

MODEL = Path(__file__).resolve().parent.parent / "src/main/resources/bettermodel/models/bigcasares_jeremy.bbmodel"
PARENT = "robot_chasis"
BONE = "luces"
LIGHTS = (
    "faro_blanco_der", "faro_blanco_izq", "faro_rojo_der", "faro_rojo_izq",
    "reflector_frontal_der", "reflector_frontal_izq", "reflector_lateral_der", "reflector_lateral_izq",
)
BONE_UUID = str(uuid.uuid5(uuid.NAMESPACE_URL, "bigcasares/jeremy/" + BONE))


def find_node(nodes, wanted):
    for node in nodes:
        if isinstance(node, dict):
            if node["uuid"] == wanted:
                return node
            found = find_node(node.get("children", []), wanted)
            if found:
                return found
    return None


def remove_everywhere(nodes, wanted):
    for node in nodes:
        if isinstance(node, dict):
            children = node.get("children", [])
            node["children"] = [child for child in children if not (isinstance(child, str) and child in wanted)]
            remove_everywhere(node["children"], wanted)


def main():
    model = json.loads(MODEL.read_text(encoding="utf-8"))
    by_name = {element["name"]: element for element in model["elements"]}
    missing = [name for name in LIGHTS if name not in by_name]
    if missing:
        raise SystemExit("missing light cubes: " + ", ".join(missing))
    light_ids = [by_name[name]["uuid"] for name in LIGHTS]
    groups = {group["name"]: group for group in model["groups"]}
    parent = groups[PARENT]

    # The bone itself: same pivot as the chassis, no rotation, exported.
    bone = groups.get(BONE)
    if bone is None:
        bone = {key: value for key, value in parent.items() if key not in ("children", "uuid", "name")}
        bone.update({"name": BONE, "uuid": BONE_UUID, "rotation": [0, 0, 0]})
        model["groups"].append(bone)
    bone["origin"] = list(parent["origin"])
    bone["children"] = list(light_ids)
    for group in model["groups"]:
        if group is not bone and "children" in group:
            group["children"] = [child for child in group["children"] if child not in light_ids]

    # The outliner: the lights leave wherever they were and hang under the new bone, inside the chassis.
    remove_everywhere(model["outliner"], set(light_ids))
    chassis = find_node(model["outliner"], parent["uuid"])
    chassis["children"] = [child for child in chassis["children"]
                           if not (isinstance(child, dict) and child["uuid"] == bone["uuid"])]
    chassis["children"].append({"uuid": bone["uuid"], "isOpen": False, "children": list(light_ids)})
    # Blockbench 5 also lists each group's direct children in "groups": keep it the same as the outliner.
    parent["children"] = [child for child in parent.get("children", []) if child != bone["uuid"]] + [bone["uuid"]]

    # Same layout as Blockbench's own export (one-space indent), so a diff shows only what moved.
    MODEL.write_text(json.dumps(model, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print("lights moved into", BONE, "->", MODEL)


if __name__ == "__main__":
    main()
