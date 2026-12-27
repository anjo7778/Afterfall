"""Check the example blueprint metadata and find placement conflicts. Reads JSON only.

Draft format, not used by the mod, world generation or the benchmark. See blueprints/README.md.
Coordinates are blocks: x east, y up, z south. A blueprint is drawn with its lowest corner at 0, 0, 0
and its floor at y 0. A placement gives the lowest corner after turning, and the floor height. Rotation
is clockwise seen from above. Boxes are x0, y0, z0, x1, y1, z1 and include both ends.

A conflict that would destroy something is a BLOCK. One that only looks or works worse is a WARN, because
the player controls the layout.
"""
import argparse
from itertools import combinations
import json
from pathlib import Path
import re

SIDES = ("north", "east", "south", "west")  # Clockwise.
STEP = {"north": (0, -1), "east": (1, 0), "south": (0, 1), "west": (-1, 0)}
NAME = re.compile(r"[a-z][a-z0-9_]*")
FULL_ID = re.compile(r"afterfall:[a-z][a-z0-9_]*")
BLUEPRINT = {"format", "id", "revision", "status", "category", "size", "foundation", "clearance", "doors",
             "stages", "optional_stages", "usable_after"}
ROOM = {"where", "hosts", "equipment"}  # Extra fields of a blueprint that is added to a finished parent.
DOOR = {"id", "at", "width", "height", "facing", "approach", "needs_path"}
STAGE = {"id", "requires", "box", "doors"}
MARKER = {"id", "kind", "box"}  # A hint for the player. It cannot name a block, an item or a stage.
EQUIPMENT = ("machine", "wiring")
SITE = {"format", "id", "status", "bounds", "reserved", "placements"}
BLOCK, WARN = "BLOCK", "WARN"


def fields(data, expected, where):
    if data.keys() != expected:
        raise ValueError(f"{where} fields differ from the format: {sorted(data.keys() ^ expected)}")


def inside(inner, outer):
    return all(outer[i] <= inner[i] and inner[i + 3] <= outer[i + 3] for i in range(3))


def overlaps(a, b):
    return all(a[i] <= b[i + 3] and b[i] <= a[i + 3] for i in range(3))


def ordered(box):
    return len(box) == 6 and all(type(v) is int for v in box) and all(box[i] <= box[i + 3] for i in range(3))


def solid(blueprint):
    x, y, z = blueprint["size"]
    return 0, -blueprint["foundation"], 0, x - 1, y - 1, z - 1


def door_box(door):
    x, y, z = door["at"]
    along_x = door["facing"] in ("north", "south")
    return (x, y, z, x + (door["width"] - 1 if along_x else 0), y + door["height"] - 1,
            z + (0 if along_x else door["width"] - 1))


def approach_box(door):
    """The blocks outside a door that must stay free, without the door itself."""
    x0, y0, z0, x1, y1, z1 = door_box(door)
    dx, dz = STEP[door["facing"]]
    n = door["approach"]
    return (x0 + (dx if dx > 0 else dx * n), y0, z0 + (dz if dz > 0 else dz * n),
            x1 + (dx if dx < 0 else dx * n), y1, z1 + (dz if dz < 0 else dz * n))


def turn_side(side, rotation):
    return SIDES[(SIDES.index(side) + rotation // 90) % 4]


def turn_box(box, size, rotation):
    """Turn a box inside a blueprint clockwise, so the turned footprint again starts at 0, 0."""
    x0, y0, z0, x1, y1, z1 = box
    width, _, depth = size
    for _ in range(rotation // 90):
        x0, z0, x1, z1 = depth - 1 - z1, x0, depth - 1 - z0, x1
        width, depth = depth, width
    return x0, y0, z0, x1, y1, z1


def move_box(box, size, item):
    """Turn and shift a box the way a placement does."""
    x, y, z = item["at"]
    a = turn_box(box, size, item["rotation"])
    return a[0] + x, a[1] + y, a[2] + z, a[3] + x, a[4] + y, a[5] + z


def valid_position(item):
    return (type(item["rotation"]) is int and item["rotation"] in (0, 90, 180, 270) and len(item["at"]) == 3
            and all(type(v) is int for v in item["at"]))


def check_blueprint(data):
    problems, where = [], str(data.get("id"))
    markers, room = data.get("markers", []), "where" in data
    fields({key: value for key, value in data.items() if key != "markers"}, BLUEPRINT | (ROOM if room else set()), where)
    for marker in markers:
        fields(marker, MARKER, f"{where} marker")
    fields(data["clearance"], {*SIDES, "above"}, f"{where} clearance")
    for door in data["doors"]:
        fields(door, DOOR, f"{where} door")
    for stage in data["stages"]:
        fields(stage, STAGE, f"{where} stage")

    def need(good, text):
        if not good:
            problems.append(f"{where} {text}")

    need(data["format"] == 1 and data["status"] == "example", "is not a format 1 example")
    need(FULL_ID.fullmatch(where), "has an invalid id")
    need(type(data["revision"]) is int and data["revision"] >= 1, "needs a revision of at least 1")
    numbers = [*data["size"], data["foundation"], *data["clearance"].values()]
    if len(data["size"]) != 3 or any(type(v) is not int or v < 0 for v in numbers) or not all(data["size"]):
        return problems + [f"{where} has an invalid size, foundation or clearance"]
    if room:
        need(data["where"] in ("inside", "attached"), "must be inside or attached")
        need(data["where"] != "inside" or data["foundation"] == 0, "is inside its parent and cannot have a foundation")
        need(set(data["equipment"]) <= set(EQUIPMENT), "needs an unknown kind of equipment")
    whole = solid(data)
    for kind in ("doors", "stages"):
        names = [part["id"] for part in data[kind]]
        need(names and len(names) == len(set(names)), f"needs unique {kind}")
        need(all(NAME.fullmatch(name) for name in names), f"has an invalid id in {kind}")
    doors = {}
    for door in data["doors"]:
        name = door["id"]
        if door["facing"] not in SIDES or min(door["width"], door["height"], door["approach"]) < 1:
            problems.append(f"{where} door {name} has an invalid side or size")
            continue
        box = doors[name] = door_box(door)
        dx, dz = STEP[door["facing"]]
        edge = {(0, -1): box[2] == 0, (0, 1): box[5] == whole[5], (-1, 0): box[0] == 0, (1, 0): box[3] == whole[3]}
        need(inside(box, whole) and edge[dx, dz], f"door {name} is not in the {door['facing']} outer wall")
        need(door["approach"] <= data["clearance"][door["facing"]],
             f"door {name} needs more free space than the {door['facing']} clearance")
    for (a, first), (b, second) in combinations(doors.items(), 2):
        need(not overlaps(first, second), f"doors {a} and {b} overlap")
    names = [marker["id"] for marker in markers]
    need(len(names) == len(set(names)) and all(NAME.fullmatch(name) for name in names), "needs unique valid markers")
    for marker in markers:
        name = marker["id"]
        need(marker["kind"] in EQUIPMENT, f"marker {name} has an unknown kind")
        if not ordered(marker["box"]) or not inside(marker["box"], whole):
            problems.append(f"{where} marker {name} is outside the building")
            continue
        for door, box in doors.items():
            need(not overlaps(marker["box"], box), f"marker {name} is in door {door}")
    optional = set(data["optional_stages"])
    done, opened, top = set(), [], -data["foundation"]
    for stage in data["stages"]:
        name = stage["id"]
        need(set(stage["requires"]) <= done, f"stage {name} requires a stage that does not come before it")
        need(done == set() or stage["requires"], f"stage {name} requires nothing but is not the first stage")
        need(name in optional or not optional & set(stage["requires"]), f"stage {name} requires an optional stage")
        done.add(name)
        if not ordered(stage["box"]) or not inside(stage["box"], whole):
            problems.append(f"{where} stage {name} is outside the building")
            continue
        if name not in optional:
            top = max(top, stage["box"][4])
        opened += stage["doors"]
        for door in stage["doors"]:
            need(door in doors and inside(doors[door], stage["box"]), f"stage {name} does not contain door {door}")
    needs_path = {door["id"] for door in data["doors"] if door["needs_path"]}
    need(not any(needs_path & set(stage["doors"]) for stage in data["stages"] if stage["id"] in optional),
         "needs a path to a door of an optional stage")
    need(sorted(opened) == sorted(doors), "must open every door in exactly one stage")
    need(top == whole[4], "stages do not reach the full height")
    need(optional <= done, "has an unknown optional stage")
    need(data["usable_after"] in done - optional, "is usable after an unknown stage or an optional one")
    return problems


def check_hosts(catalog):
    """Every room type must have a chain of parents that ends at a building."""
    problems = []
    reached = {name for name, data in catalog.items() if "where" not in data}
    rooms = catalog.keys() - reached
    for name in sorted(rooms):
        problems += [f"{name} has unknown host {host}" for host in catalog[name]["hosts"] if host not in catalog]
    while True:
        more = {name for name in rooms - reached if reached & set(catalog[name]["hosts"])}
        if not more:
            break
        reached |= more
    return problems + [f"{name} can never be built, its hosts are missing or form a cycle"
                       for name in sorted(rooms - reached)]


def check_registry(registry, blueprints):
    """Ids may be added but never dropped or reused for another shape under the same revision."""
    problems = []
    if registry.get("format") != 1:
        problems.append("Registry is not format 1")
    known = registry["blueprints"]
    problems += [f"{name} is registered but missing" for name in sorted(known.keys() - blueprints.keys())]
    problems += [f"{name} is not registered" for name in sorted(blueprints.keys() - known.keys())]
    for name in sorted(known.keys() & blueprints.keys()):
        old, new = known[name], blueprints[name]
        for kind in ("doors", "stages"):
            before, now = set(old[kind]), {part["id"] for part in new[kind]}
            problems += [f"{name} dropped or renamed {kind} id {part}" for part in sorted(before - now)]
            problems += [f"{name} has unregistered {kind} id {part}" for part in sorted(now - before)]
        if new["revision"] != old["revision"]:
            problems.append(f"{name} has revision {new['revision']}, registered {old['revision']}")
        elif new["size"] != old["size"]:
            problems.append(f"{name} changed size without a new revision")
    return problems


def boxes(blueprint, move):
    """Return the solid box, the box including clearance, and each door's approach, all moved into place."""
    x0, y0, z0, x1, y1, z1 = solid(blueprint)
    free = blueprint["clearance"]
    keep = x0 - free["west"], y0, z0 - free["north"], x1 + free["east"], y1 + free["above"], z1 + free["south"]
    return (move((x0, y0, z0, x1, y1, z1)), move(keep),
            {door["id"]: move(approach_box(door)) for door in blueprint["doors"]})


def place(item, blueprint):
    return boxes(blueprint, lambda box: move_box(box, blueprint["size"], item))


def split_reserved(site):
    """Return the solid boxes and the open areas of a site by id."""
    return tuple({part["id"]: tuple(part["box"]) for part in site["reserved"] if part["kind"] == kind}
                 for kind in ("solid", "open"))


def ground_conflicts(name, body, keep, site):
    found = []
    blocks, areas = split_reserved(site)
    if not inside(body, site["bounds"]):
        found.append((BLOCK, f"{name} is out of bounds"))
    elif not inside(keep, site["bounds"]):
        found.append((WARN, f"{name} has its clearance out of bounds"))
    for other, box in blocks.items():
        if overlaps(body, box):
            found.append((BLOCK, f"{name} overlaps {other}"))
        elif overlaps(keep, box):
            found.append((WARN, f"{name} has too little space beside {other}"))
    return found + [(WARN, f"{name} blocks open area {other}") for other, box in areas.items() if overlaps(body, box)]


def path_conflicts(name, blueprint, wanted, paths, areas):
    """Check each named path. A door that needs none may still be given one, such as an ambulance lane."""
    found = [(BLOCK, f"{name} names unknown door {door}") for door in sorted(wanted.keys() - paths.keys())]
    required = {door["id"] for door in blueprint["doors"] if door["needs_path"]}
    found += [(WARN, f"{name} door {door} has no path") for door in sorted(required - wanted.keys())]
    for door in sorted(wanted.keys() & paths.keys()):
        # Naming the area also catches a gatehouse placed back to front.
        area = areas.get(wanted[door])
        if not area or not inside(paths[door], area):
            found.append((WARN, f"{name} door {door} has no path to {wanted[door]}"))
    return found


def pair_conflicts(a, body_a, keep_a, b, body_b, keep_b):
    if overlaps(body_a, body_b):
        return [(BLOCK, f"{a} overlaps {b}")]
    if overlaps(body_a, keep_b) or overlaps(body_b, keep_a):
        return [(WARN, f"{a} and {b} are too close")]
    return []


def check_ground(site):
    """Check a settlement type without its example buildings."""
    where = str(site.get("id"))
    fields(site, SITE, where)
    problems = []
    if site["format"] != 1 or site["status"] != "example" or not FULL_ID.fullmatch(where):
        problems.append("is not a format 1 example with a valid id")
    if not ordered(site["bounds"]):
        return problems + ["has invalid bounds"]
    names = [part["id"] for part in (*site["reserved"], *site["placements"])]
    if len(names) != len(set(names)) or not all(NAME.fullmatch(name) for name in names):
        problems.append("needs unique valid ids")
    for part in site["reserved"]:
        fields(part, {"id", "kind", "box"}, f"{where} reserved area")
        if part["kind"] not in ("solid", "open") or not ordered(part["box"]) or not inside(part["box"], site["bounds"]):
            problems.append(f"area {part['id']} is invalid or out of bounds")
    if not problems:
        blocks, areas = (found.items() for found in split_reserved(site))
        for (a, first), (b, second) in [*combinations(blocks, 2), *((x, y) for x in blocks for y in areas)]:
            if overlaps(first, second):
                problems.append(f"{a} overlaps {b}")
    return problems


def check_site(site, blueprints):
    """Return (BLOCK or WARN, text) for a settlement type and its example buildings."""
    where = str(site.get("id"))
    found = [(BLOCK, f"{where} {text}") for text in check_ground(site)]
    if found:
        return found
    placed = []
    for item in site["placements"]:
        fields(item, {"id", "blueprint", "revision", "at", "rotation", "paths"}, f"{where} placement")
        name, blueprint = item["id"], blueprints.get(item["blueprint"])
        if not blueprint or item["revision"] != blueprint["revision"]:
            found.append((BLOCK, f"{name} uses unknown {item['blueprint']} revision {item['revision']}"))
        elif "where" in blueprint:
            found.append((BLOCK, f"{name} is a room and needs a finished parent"))
        elif not valid_position(item):
            found.append((BLOCK, f"{name} has an invalid position or rotation"))
        else:
            body, keep, paths = place(item, blueprint)
            placed.append((name, body, keep))
            found += ground_conflicts(name, body, keep, site)
            found += path_conflicts(name, blueprint, item["paths"], paths, split_reserved(site)[1])
    for first, second in combinations(placed, 2):
        found += pair_conflicts(*first, *second)
    return [(level, f"{where} {text}") for level, text in found]


def load(folder):
    """Return the registry, buildings and rooms by id, and the sites, refusing two files with one id."""
    def read(path):
        return json.loads(path.read_text(encoding="utf8"))

    def by_id(paths):
        found = {}
        for path in sorted(paths):
            data = read(path)
            if data["id"] in found:
                raise ValueError(f"Duplicate id {data['id']} in {path}")
            found[data["id"]] = data
        return found

    buildings = [path for path in folder.glob("*.json") if path.name != "registry.json"]
    return (read(folder / "registry.json"), by_id([*buildings, *(folder / "rooms").glob("*.json")]),
            by_id((folder / "sites").glob("*.json")))


def check(registry, blueprints, sites):
    problems = [problem for data in blueprints.values() for problem in check_blueprint(data)]
    problems += check_registry(registry, blueprints) + check_hosts(blueprints)
    if problems:
        return [(BLOCK, text) for text in problems]  # Placements are only meaningful with valid blueprints.
    return [finding for site in sites.values() for finding in check_site(site, blueprints)]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("folder", type=Path, nargs="?", default=Path(__file__).with_name("blueprints"))
    folder = parser.parse_args(argv).folder
    registry, blueprints, sites = load(folder)
    found = check(registry, blueprints, sites)
    for level, text in found:
        print(level, text)
    if not blueprints or not sites:
        print("BLOCK no blueprints or sites found")
        return 1
    blocked = any(level == BLOCK for level, _ in found)
    if not blocked:
        rooms = sum("where" in data for data in blueprints.values())
        print(f"PASS {len(blueprints) - rooms} buildings, {rooms} rooms, {len(sites)} sites, {len(found)} warnings")
    return int(blocked)


if __name__ == "__main__":
    raise SystemExit(main())
