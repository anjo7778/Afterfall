"""Replay a player's settlement choices offline. Reads JSON only and changes no world.

Draft model, not used by the mod or the benchmark. See blueprints/README.md. The player picks a settlement
type, then any first building, then adds rooms to finished parents. Construction and equipment are tracked
separately. Nothing here installs equipment: it only records what the player did.
"""
import argparse
from copy import deepcopy
import json
from pathlib import Path

import blueprint_check as bc
from blueprint_check import BLOCK, WARN

PLACED = {"id", "blueprint", "revision", "at", "rotation"}
ACTIONS = {"choose_settlement": {"type"}, "place": PLACED | {"paths", "skip"}, "add_room": PLACED | {"parent"},
           "start": {"id"}, "finish": {"id"}, "interrupt": {"id"}, "resume": {"id"}, "cancel": {"id"},
           "install": {"id", "in", "kind", "box", "by"}, "uninstall": {"id", "by"}, "report": {"id", "working"}}


def new_state():
    return {"format": 1, "type": None, "entries": {}, "equipment": {}}


def needed_stages(entry, blueprint):
    return [stage["id"] for stage in blueprint["stages"] if stage["id"] not in entry["skip"]]


def construction(entry, blueprint):
    if entry["done"] == needed_stages(entry, blueprint):
        return "complete"
    if entry["paused"]:
        return "interrupted"
    if entry["stage"]:
        return "building"
    return "waiting" if entry["done"] else "planned"


def locate(state, catalog, name, box):
    """Move a box from an entry's own coordinates, through all its parents, to site coordinates."""
    entry = state["entries"][name]
    box = bc.move_box(box, catalog[entry["blueprint"]]["size"], entry)
    return locate(state, catalog, entry["parent"], box) if entry["parent"] else box


def body_of(state, catalog, name):
    return locate(state, catalog, name, bc.solid(catalog[state["entries"][name]["blueprint"]]))


def equipment_in(state, box):
    return sorted(name for name, item in state["equipment"].items() if bc.overlaps(item["box"], box))


def status(state, catalog, name):
    """Return construction, whether the building can be used, and equipment, which never affect each other."""
    entry = state["entries"][name]
    blueprint = catalog[entry["blueprint"]]
    built = construction(entry, blueprint)
    kinds = blueprint.get("equipment", [])
    if not kinds:
        equipment = "not needed"
    else:
        body = body_of(state, catalog, name)
        own = [item for item in state["equipment"].values() if bc.inside(item["box"], body)]
        missing = [kind for kind in kinds if not any(item["kind"] == kind for item in own)]
        idle = [kind for kind in kinds if not any(item["kind"] == kind and item["working"] for item in own)]
        if missing:
            equipment = "missing " + ", ".join(missing)
        elif idle:
            equipment = "not working: " + ", ".join(idle)
        else:
            equipment = "ready" if built == "complete" else "waiting for construction"
    return {"construction": built, "usable": blueprint["usable_after"] in entry["done"], "equipment": equipment}


def check_state(state, catalog, sites):
    """Find a damaged saved state, such as a lost parent or rooms that are each other's parent."""
    problems, entries = [], state["entries"]
    if state["format"] != 1:
        problems.append("state is not format 1")
    if state["type"] not in sites and (state["type"] is not None or entries or state["equipment"]):
        problems.append(f"unknown settlement type {state['type']}")
    for name, entry in entries.items():
        blueprint = catalog.get(entry["blueprint"])
        if not blueprint or blueprint["revision"] != entry["revision"]:
            problems.append(f"{name} uses unknown {entry['blueprint']} revision {entry['revision']}")
            continue
        parent = entry["parent"]
        if ("where" in blueprint) != bool(parent):
            problems.append(f"{name} is a room without a parent" if not parent else f"{name} is a building with a parent")
        seen, up = {name}, parent
        while up:
            if up in seen:
                problems.append(f"{name} has parents that form a cycle")
                break
            if up not in entries:
                problems.append(f"{name} is missing parent {up}")
                break
            seen.add(up)
            up = entries[up]["parent"]
        needed, count = needed_stages(entry, blueprint), len(entry["done"])
        if entry["done"] != needed[:count] or entry["stage"] not in (None, *needed[count:count + 1]) or (
                entry["paused"] and not entry["stage"]):
            problems.append(f"{name} has impossible construction progress")
        above = entries.get(parent)
        host = above and catalog.get(above["blueprint"])
        if host and construction(above, host) != "complete":
            problems.append(f"{name} was added to unfinished {parent}")
    return problems


def fit(state, catalog, site, name):
    """Compare one new entry with its parent, the ground, the other entries and the player's equipment."""
    entry = state["entries"][name]
    blueprint, parent = catalog[entry["blueprint"]], entry["parent"]
    within = blueprint.get("where") == "inside"
    body, keep, paths = bc.boxes(blueprint, lambda box: locate(state, catalog, name, box))
    found = []
    if parent:
        above = state["entries"][parent]
        host = catalog[above["blueprint"]]
        own = bc.move_box(bc.solid(blueprint), blueprint["size"], entry)  # In the parent's own coordinates.
        x0, y0, z0, x1, y1, z1 = bc.solid(host)
        if within and not bc.inside(own, (1, 0, 1, x1 - 1, y1 - 1, z1 - 1)):
            found.append((BLOCK, f"{name} does not fit inside the walls of {parent}"))
        if not within and not any(bc.overlaps(own, side) for side in ((x0 - 1, y0, z0, x1 + 1, y1, z1),
                                                                     (x0, y0, z0 - 1, x1, y1, z1 + 1))):
            found.append((BLOCK, f"{name} does not touch {parent}"))
        skipped = {door for stage in host["stages"] if stage["id"] in above["skip"] for door in stage["doors"]}
        for door in host["doors"]:
            dx, dz = bc.STEP[door["facing"]]
            a = bc.door_box(door)
            space = (a[0] - dx, a[1], a[2] - dz, a[3] - dx, a[4], a[5] - dz) if within else bc.approach_box(door)
            if door["id"] not in skipped and bc.overlaps(own, space):
                found.append((WARN, f"{name} stands in front of {parent} door {door['id']}"))
    if not within:
        found += bc.ground_conflicts(name, body, keep, site)
        skipped = {door for stage in blueprint["stages"] if stage["id"] in entry["skip"] for door in stage["doors"]}
        built = {door: box for door, box in paths.items() if door not in skipped}
        found += bc.path_conflicts(name, blueprint, entry["paths"], built, bc.split_reserved(site)[1])
    for other, item in state["entries"].items():
        other_within = catalog[item["blueprint"]].get("where") == "inside"
        # Inside rooms only meet other rooms of the same parent. Their parent stands for them elsewhere.
        if other == name or within != other_within or (within and item["parent"] != parent):
            continue
        other_body, other_keep, _ = bc.boxes(catalog[item["blueprint"]],
                                             lambda box, other=other: locate(state, catalog, other, box))
        pair = bc.pair_conflicts(name, body, keep, other, other_body, other_keep)
        found += [(level, text) for level, text in pair if level == BLOCK or other != parent]
    return found + [(BLOCK, f"{name} would destroy {item}, installed by the player") for item in equipment_in(state, body)]


def apply(state, action, catalog, sites):
    """Return the next state and what was found. Any BLOCK leaves the state exactly as it was."""
    new = deepcopy(state)
    problems = check_state(state, catalog, sites)
    found = [(BLOCK, text) for text in problems] or _apply(new, action, catalog, sites)
    return (state if any(level == BLOCK for level, _ in found) else new), found


def _apply(state, action, catalog, sites):
    do, entries, equipment = action.get("do"), state["entries"], state["equipment"]
    if do not in ACTIONS or action.keys() != ACTIONS[do] | {"do"}:
        return [(BLOCK, f"invalid action {do}")]
    if do == "choose_settlement":
        if action["type"] not in sites:
            return [(BLOCK, f"unknown settlement type {action['type']}")]
        if entries or equipment:
            return [(BLOCK, "the settlement type is fixed once something is placed")]
        state["type"] = action["type"]
        return []
    if not state["type"]:
        return [(BLOCK, "choose a settlement type first")]
    name = action["id"]

    if do in ("place", "add_room", "install"):
        if not bc.NAME.fullmatch(name) or name in entries or name in equipment:
            return [(BLOCK, f"{name} is not a new valid id")]
    elif name not in (equipment if do in ("uninstall", "report") else entries):
        return [(BLOCK, f"unknown id {name}")]

    if do in ("place", "add_room"):
        blueprint, parent = catalog.get(action["blueprint"]), action.get("parent")
        if not blueprint or blueprint["revision"] != action["revision"]:
            return [(BLOCK, f"{name} uses unknown {action['blueprint']} revision {action['revision']}")]
        if not bc.valid_position(action):
            return [(BLOCK, f"{name} has an invalid position or rotation")]
        if do == "place" and "where" in blueprint:
            return [(BLOCK, f"{name} is a room and needs a finished parent")]
        if do == "add_room":
            if "where" not in blueprint:
                return [(BLOCK, f"{name} is a building, not a room")]
            if parent not in entries:
                return [(BLOCK, f"{name} is missing parent {parent}")]
            host = entries[parent]
            if host["blueprint"] not in blueprint["hosts"]:
                return [(BLOCK, f"{name} cannot be added to {host['blueprint']}")]
            if construction(host, catalog[host["blueprint"]]) != "complete":
                return [(BLOCK, f"{name} must wait until {parent} is complete")]
        skip = action.get("skip", [])
        if not set(skip) <= set(blueprint["optional_stages"]) or any(
                set(stage["requires"]) & set(skip) for stage in blueprint["stages"] if stage["id"] not in skip):
            return [(BLOCK, f"{name} cannot skip {', '.join(skip)}")]
        entries[name] = {"blueprint": action["blueprint"], "revision": action["revision"], "parent": parent,
                         "at": action["at"], "rotation": action["rotation"], "paths": action.get("paths", {}),
                         "skip": skip, "done": [], "stage": None, "paused": False}
        return fit(state, catalog, sites[state["type"]], name)

    if do in ("install", "uninstall"):
        if action["by"] != "player":
            return [(BLOCK, f"only the player may {do} {name}")]
        if do == "uninstall":
            del equipment[name]
            return []
        box, where = action["box"], action["in"]
        if action["kind"] not in bc.EQUIPMENT or not bc.ordered(box):
            return [(BLOCK, f"{name} has an invalid kind or box")]
        if where is not None:  # Coordinates are those of the room or building, otherwise of the site.
            if where not in entries:
                return [(BLOCK, f"unknown id {where}")]
            box = locate(state, catalog, where, box)
        if not bc.inside(box, sites[state["type"]]["bounds"] if where is None else body_of(state, catalog, where)):
            return [(BLOCK, f"{name} is outside {where or 'the settlement'}")]
        if equipment_in(state, box):
            return [(BLOCK, f"{name} overlaps {', '.join(equipment_in(state, box))}")]
        equipment[name] = {"kind": action["kind"], "box": list(box), "working": False}
        found = []
        for other, entry in entries.items():  # The player comes first, so work in the same place stops.
            if entry["stage"] and not entry["paused"] and bc.overlaps(box, stage_box(state, catalog, other)):
                entry["paused"] = True
                found.append((WARN, f"{other} is interrupted to protect {name}"))
        return found
    if do == "report":  # In a game this would come from the equipment itself.
        equipment[name]["working"] = bool(action["working"])
        return []

    entry = entries[name]
    blueprint = catalog[entry["blueprint"]]
    now = construction(entry, blueprint)
    allowed = {"start": ("planned", "waiting"), "finish": ("building",), "interrupt": ("building",),
               "resume": ("interrupted",), "cancel": ("planned",)}[do]
    if now not in allowed:
        return [(BLOCK, f"cannot {do} {name}, it is {now}")]
    if do == "cancel":
        del entries[name]  # Nothing is built and no room can have been added yet.
    elif do == "finish":
        entry["done"].append(entry["stage"])
        entry["stage"] = None
    elif do == "interrupt":
        entry["paused"] = True
    else:
        entry["stage"] = entry["stage"] or needed_stages(entry, blueprint)[len(entry["done"])]
        entry["paused"] = False
        return [(BLOCK, f"{name} stage {entry['stage']} would destroy {item}, installed by the player")
                for item in equipment_in(state, stage_box(state, catalog, name))]
    return []


def stage_box(state, catalog, name):
    entry = state["entries"][name]
    stage = next(stage for stage in catalog[entry["blueprint"]]["stages"] if stage["id"] == entry["stage"])
    return locate(state, catalog, name, stage["box"])


def replay(actions, catalog, sites, state=None):
    """Apply actions in order and stop at the first refused one."""
    state, found = state or new_state(), []
    for number, action in enumerate(actions, 1):
        state, now = apply(state, action, catalog, sites)
        found += [(level, f"step {number}: {text}") for level, text in now]
        if any(level == BLOCK for level, _ in now):
            break
    return state, found


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("plans", type=Path, nargs="*", help="Lists of player actions, by default all examples")
    folder = Path(__file__).with_name("blueprints")
    plans = parser.parse_args(argv).plans or sorted((folder / "plans").glob("*.json"))
    registry, catalog, sites = bc.load(folder)
    broken = [text for level, text in bc.check(registry, catalog, sites) if level == BLOCK]
    if broken or not plans:
        print("BLOCK", broken[0] if broken else "no plans found")
        return 1
    blocked = False
    for plan in plans:
        state, found = replay(json.loads(plan.read_text(encoding="utf8")), catalog, sites)
        print(f"{plan.stem}: {state['type']}")
        for level, text in found:
            print(f"  {level} {text}")
            blocked |= level == BLOCK
        for name in state["entries"]:
            now = status(state, catalog, name)
            print(f"  {name}: construction {now['construction']}, usable {'yes' if now['usable'] else 'no'}, "
                  f"equipment {now['equipment']}")
    return int(blocked)


if __name__ == "__main__":
    raise SystemExit(main())
