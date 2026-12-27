"""Check district expansion offline. Reads JSON only and changes no world.

Draft model, not used by the mod or the benchmark. See blueprints/README.md. Anyone may propose a plot, but only
the player approves it. An approved plot is a reserve: it is kept free until the player opens it for building.
A boxed-in district can grow with a separate annex that is linked by road. Existing structures are never part of a
plot, and equipment installed by the player is never built over.

Areas are x0, z0, x1, z1 and include both ends. A plot covers the full height of the map.
"""
import argparse
from collections import deque
from copy import deepcopy
import json
from pathlib import Path

import blueprint_check as bc
from blueprint_check import BLOCK, WARN
import settlement_plan as sp

DISTRICT = {"format", "id", "status", "type", "bounds", "road_width", "home", "roads", "existing", "steps"}
PLAYER_ONLY = ("approve", "reject", "open", "release")
LINKS = ("beside", "road")


def flat(box):
    return box[0], box[2], box[3], box[5]


def overlap(a, b):
    return a[0] <= b[2] and b[0] <= a[2] and a[1] <= b[3] and b[1] <= a[3]


def touch(a, b):
    """Two areas touch when they share part of an edge. A shared corner is not enough."""
    return not overlap(a, b) and (overlap((a[0] - 1, a[1], a[2] + 1, a[3]), b)
                                  or overlap((a[0], a[1] - 1, a[2], a[3] + 1), b))


def valid_area(area):
    return len(area) == 4 and all(type(v) is int for v in area) and area[0] <= area[2] and area[1] <= area[3]


def ground(district):
    """Describe the district as a site, so buildings follow the same rules as in a settlement."""
    return {"format": 1, "id": district["type"], "status": "example", "bounds": district["bounds"], "placements": [],
            "reserved": [{"id": part["id"], "kind": "solid", "box": part["box"]} for part in district["existing"]]
            + [{"id": part["id"], "kind": "open", "box": part["box"]} for part in district["roads"]]}


def check_district(district):
    where = str(district.get("id"))
    bc.fields(district, DISTRICT, where)
    for part in district["roads"]:
        bc.fields(part, {"id", "box"}, f"{where} road")
    for part in district["existing"]:
        bc.fields(part, {"id", "source", "box"}, f"{where} existing structure")
    problems = bc.check_ground(ground(district))
    if district["format"] != 1 or district["status"] != "example" or not bc.FULL_ID.fullmatch(where):
        problems.append("is not a format 1 example with a valid id")
    if type(district["road_width"]) is not int or district["road_width"] < 1:
        problems.append("has an invalid road width")
    if any(part["source"] not in ("zct", "player") for part in district["existing"]):
        problems.append("has an existing structure of unknown source")
    if not problems:
        problems = check_plots(district, new_state(district))
    return [f"{where} {text}" for text in problems]


def new_state(district):
    return {"format": 1, "district": district["id"], "proposals": {},
            "plots": {"home": {"link": "home", "area": list(district["home"]), "open": True}},
            "settlement": {**sp.new_state(), "type": district["type"]}}


def grouped(plots, start):
    """Return the named plots and every plot that can be reached from them by touching."""
    found, queue = set(start), deque(start)
    while queue:
        area = plots[queue.popleft()]["area"]
        for name in plots.keys() - found:
            if touch(area, plots[name]["area"]):
                found.add(name)
                queue.append(name)
    return found


def taken(district, state, area):
    """Return what already stands in an area that no plot may cover, by name."""
    found = [f"existing structure {part['id']}" for part in district["existing"] if overlap(flat(part["box"]), area)]
    found += [f"road {part['id']}" for part in district["roads"] if overlap(flat(part["box"]), area)]
    return found + [f"plot {name}" for name, plot in state["plots"].items() if overlap(plot["area"], area)]


def equipment(state, area):
    return sorted(name for name, item in state["settlement"]["equipment"].items() if overlap(flat(item["box"]), area))


def road_steps(district, state, starts, avoid=()):
    """Return the road distance from the plots to every square as wide as the road. The whole width must be free."""
    width, cells = district["road_width"], set()
    for road in district["roads"]:
        x0, z0, x1, z1 = flat(road["box"])
        blocked = [flat(item["box"]) for item in state["settlement"]["equipment"].values()
                   if bc.overlaps(item["box"], road["box"])]
        cells |= {(x, z) for x in range(x0, x1 + 1) for z in range(z0, z1 + 1)
                  if not any(overlap((x, z, x, z), box) for box in blocked)}
    # Where two roads cross, equipment on either one blocks both.
    for item in state["settlement"]["equipment"].values():
        if any(bc.overlaps(item["box"], road["box"]) for road in district["roads"]):
            x0, z0, x1, z1 = flat(item["box"])
            cells -= {(x, z) for x in range(x0, x1 + 1) for z in range(z0, z1 + 1)}
    for x0, z0, x1, z1 in avoid:
        cells -= {(x, z) for x in range(x0, x1 + 1) for z in range(z0, z1 + 1)}
    spots = {(x, z) for x, z in cells if all((x + a, z + b) in cells for a in range(width) for b in range(width))}
    steps = {spot: 0 for area in starts for spot in squares_beside(area, width) if spot in spots}
    queue = deque(steps)
    while queue:
        x, z = spot = queue.popleft()
        for near in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)):
            if near in spots and near not in steps:
                steps[near] = steps[spot] + 1
                queue.append(near)
    return steps


def squares_beside(area, width):
    """List the squares of the given width that share part of an edge with an area."""
    x0, z0, x1, z1 = area
    found = [(x, z) for z in (z0 - width, z1 + 1) for x in range(x0 - width + 1, x1 + 1)]
    return found + [(x, z) for x in (x0 - width, x1 + 1) for z in range(z0 - width + 1, z1 + 1)]


def nearest(steps, area, width):
    """Return the shortest known distance to an area, or None."""
    return min((steps[spot] for spot in squares_beside(area, width) if spot in steps), default=None)


def route(district, state, starts, end):
    """Return the shortest road distance in blocks between plots, or None."""
    return nearest(road_steps(district, state, starts), end, district["road_width"])


def links(district, state):
    """Return the road distance from the home plots to every annex, or None where the road is cut."""
    plots = state["plots"]
    home = [plots[name]["area"] for name in grouped(plots, ["home"])]
    return {name: route(district, state, home, plot["area"]) for name, plot in plots.items() if plot["link"] == "road"}


def room_beside(district, state, area):
    """Find a free place of the same size, in either direction, that touches the home plots."""
    plots, bounds = state["plots"], flat(district["bounds"])
    long, short = area[2] - area[0], area[3] - area[1]
    for name in sorted(grouped(plots, ["home"])):
        x0, z0, x1, z1 = plots[name]["area"]
        for w, d in sorted({(long, short), (short, long)}):
            spots = [(x, z) for x in (x0 - w - 1, x1 + 1) for z in range(z0 - d, z1 + 1)]
            spots += [(x, z) for z in (z0 - d - 1, z1 + 1) for x in range(x0 - w, x1 + 1)]
            for x, z in spots:
                place = x, z, x + w, z + d
                if (bounds[0] <= x and bounds[1] <= z and place[2] <= bounds[2] and place[3] <= bounds[3]
                        and not taken(district, state, place) and not equipment(state, place)):
                    return place
    return None


def check_new_plot(district, state, name, plot):
    area, plots, bounds = plot["area"], state["plots"], flat(district["bounds"])
    if plot["link"] not in LINKS or not valid_area(area):
        return [(BLOCK, f"{name} has an invalid link or area")]
    if area[0] < bounds[0] or area[1] < bounds[1] or area[2] > bounds[2] or area[3] > bounds[3]:
        return [(BLOCK, f"{name} is out of bounds")]
    found = [(BLOCK, f"{name} would cover {other}") for other in taken(district, state, area)]
    if found:
        return found
    found = [(WARN, f"{name} contains {item}, installed by the player. It stays, and nothing may be built over it")
             for item in equipment(state, area)]
    beside = any(touch(area, other["area"]) for other in plots.values())
    if plot["link"] == "beside":
        return found if beside else [(BLOCK, f"{name} does not touch the district")]
    if beside:
        return [(BLOCK, f"{name} touches the district, so it is not a separate annex")]
    home = [plots[other]["area"] for other in grouped(plots, ["home"])]
    if route(district, state, home, area) is None:
        return [(BLOCK, f"{name} cannot be reached by road")]
    free = room_beside(district, state, area)
    if free:
        found.append((WARN, f"{name} is separate, but there is still room beside the district at {free}"))
    return found


def check_buildings(district, state, names=None):
    """Every building must stand on opened plots. It may cross from one to the next."""
    problems, settlement = [], state["settlement"]
    sites = catalog_of(district)
    for name in names if names is not None else settlement["entries"]:
        x0, z0, x1, z1 = flat(sp.body_of(settlement, sites[0], name))
        for x, z in ((x, z) for x in range(x0, x1 + 1) for z in range(z0, z1 + 1)):
            on = [plot for plot, data in state["plots"].items() if overlap(data["area"], (x, z, x, z))]
            if not on or not state["plots"][on[0]]["open"]:
                problems.append(f"{name} needs reserve {on[0]} to be opened first" if on else
                                f"{name} is outside the district")
                break
    return problems


def catalog_of(district):
    """Return the blueprints and the district as the only settlement type."""
    return bc.load(Path(__file__).with_name("blueprints"))[1], {district["type"]: ground(district)}


def check_plots(district, state):
    """Find a damaged saved state. A cut road is not damage, because the player can clear it."""
    plots, problems = state["plots"], []
    if state["format"] != 1 or state["district"] != district["id"]:
        problems.append("state belongs to another format or district")
    if plots.get("home", {}).get("area") != list(district["home"]) or plots["home"]["link"] != "home":
        return problems + ["state has no valid home plot"]
    bounds = flat(district["bounds"])
    for name, plot in plots.items():
        area = plot["area"]
        if not valid_area(area) or plot["link"] not in (*LINKS, "home") or (plot["link"] == "home") != (name == "home"):
            return problems + [f"plot {name} has an invalid link or area"]
        if area[0] < bounds[0] or area[1] < bounds[1] or area[2] > bounds[2] or area[3] > bounds[3]:
            problems.append(f"plot {name} is out of bounds")
        problems += [f"plot {name} covers {other}" for other in taken(district, state, area) if other != f"plot {name}"]
    held = grouped(plots, [name for name, plot in plots.items() if plot["link"] != "beside"])
    return problems + [f"plot {name} has lost its connection" for name in sorted(plots.keys() - held)]


def apply(district, state, action):
    """Return the next state and what was found. Any BLOCK leaves the state exactly as it was."""
    catalog, sites = catalog_of(district)
    problems = check_plots(district, state) or sp.check_state(state["settlement"], catalog, sites) or check_buildings(
        district, state)
    new = deepcopy(state)
    found = [(BLOCK, text) for text in problems] or _apply(district, new, action, catalog, sites)
    return (state if any(level == BLOCK for level, _ in found) else new), found


def _apply(district, state, action, catalog, sites):
    do, plots, proposals, settlement = action.get("do"), state["plots"], state["proposals"], state["settlement"]
    used = {*plots, *settlement["entries"], *settlement["equipment"], *(part["id"] for part in sites[district["type"]]["reserved"])}
    if do == "propose":
        if action.keys() != {"do", "id", "link", "area", "by"}:
            return [(BLOCK, "invalid action propose")]
        name = action["id"]
        if not bc.NAME.fullmatch(name) or name in used or name in proposals:
            return [(BLOCK, f"{name} is not a new valid id")]
        proposals[name] = {"link": action["link"], "area": action["area"], "by": action["by"]}
        return check_new_plot(district, state, name, proposals[name])
    if do in PLAYER_ONLY:
        if action.keys() != {"do", "id", "by"}:
            return [(BLOCK, f"invalid action {do}")]
        name = action["id"]
        if action["by"] != "player":
            return [(BLOCK, f"only the player may {do} {name}")]
        if name not in (proposals if do in ("approve", "reject") else plots):
            return [(BLOCK, f"unknown id {name}")]
        if do == "reject":
            del proposals[name]
        elif do == "approve":  # Checked again, because the district may have changed since the proposal.
            plot = proposals.pop(name)
            if name in used:
                return [(BLOCK, f"{name} is not a new valid id")]
            found = check_new_plot(district, state, name, plot)
            plots[name] = {"link": plot["link"], "area": plot["area"], "open": False}
            return found
        elif do == "open":
            if plots[name]["open"]:
                return [(BLOCK, f"{name} is already open")]
            plots[name]["open"] = True
        else:
            if name == "home":
                return [(BLOCK, "the home plot cannot be released")]
            area = plots[name]["area"]
            held = [entry for entry in settlement["entries"] if overlap(flat(sp.body_of(settlement, catalog, entry)), area)]
            held += equipment(state, area)
            if held:
                return [(BLOCK, f"{name} still holds {', '.join(held)}")]
            del plots[name]
            return [(BLOCK, text) for text in check_plots(district, state)]
        return []
    if do == "choose_settlement":
        return [(BLOCK, "the settlement type is fixed by the district")]
    if do in ("place", "add_room", "install") and action.get("id") in used:
        return [(BLOCK, f"{action['id']} is not a new valid id")]
    before = links(district, state)
    state["settlement"], found = sp.apply(settlement, action, catalog, sites)
    if any(level == BLOCK for level, _ in found):
        return found
    if do in ("place", "add_room"):
        found += [(BLOCK, text) for text in check_buildings(district, state, [action["id"]])]
    after = links(district, state)
    return found + [(WARN, f"the road to {name} is cut") for name in after if before[name] is not None and after[name] is None]


def replay(district, actions, state=None):
    """Apply actions in order and stop at the first refused one."""
    state, found = state or new_state(district), []
    for number, action in enumerate(actions, 1):
        state, now = apply(district, state, action)
        found += [(level, f"step {number}: {text}") for level, text in now]
        if any(level == BLOCK for level, _ in now):
            break
    return state, found


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("districts", type=Path, nargs="*", help="District files, by default all examples")
    paths = parser.parse_args(argv).districts
    paths = paths or sorted((Path(__file__).with_name("blueprints") / "districts").glob("*.json"))
    if not paths:
        print("BLOCK no districts found")
        return 1
    blocked = False
    for path in paths:
        district = json.loads(path.read_text(encoding="utf8"))
        problems = check_district(district)
        if problems:
            print(*(f"BLOCK {text}" for text in problems), sep="\n")
            blocked = True
            continue
        state, found = replay(district, district["steps"])
        distance = links(district, state)
        print(district["id"])
        for level, text in found:
            print(f"  {level} {text}")
            blocked |= level == BLOCK
        for name, plot in state["plots"].items():
            road = "" if name not in distance else ", road cut" if distance[name] is None else f", {distance[name]} blocks by road"
            print(f"  plot {name}: {plot['link']}, {'open' if plot['open'] else 'reserve'}{road}")
        for name, plot in state["proposals"].items():
            print(f"  proposal {name}: {plot['link']}, waiting for the player")
    return int(blocked)


if __name__ == "__main__":
    raise SystemExit(main())
