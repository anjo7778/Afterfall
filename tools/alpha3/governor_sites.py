"""Tell a settlement governor where a building could go, and why not elsewhere. Reads JSON only.

Draft report, not used by the mod or the benchmark. See blueprints/README.md. It never changes the district it is
given. Every option is tried on a copy first, and each one still needs the player.

All needs are worked out again every time, by priority and then by id, so two needs are never given the same land.
Whether the governor should be notified again is a separate answer and never changes the search.

Options are looked for in this order: a plot asked for by the same need, free space on an open plot, a reserve, land
beside the district, and a separate annex along a road that can be reached. The search stops at the first option
without warnings.
"""
import argparse
from collections import Counter
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import re

import blueprint_check as bc
from blueprint_check import BLOCK
import district_plan as dp
import settlement_plan as sp

INPUT = {"district", "needs", "hazards", "declined", "asked"}


class Grid:
    """Answer quickly whether any marked block lies in an area."""

    def __init__(self, bounds, areas):
        self.x, self.z = bounds[0], bounds[1]
        self.w, self.d = bounds[2] - bounds[0] + 1, bounds[3] - bounds[1] + 1
        marked = [[0] * (self.d + 1) for _ in range(self.w + 1)]
        for x0, z0, x1, z1 in areas:
            for x in range(max(x0 - self.x, 0), min(x1 - self.x + 1, self.w)):
                for z in range(max(z0 - self.z, 0), min(z1 - self.z + 1, self.d)):
                    marked[x + 1][z + 1] = 1
        for x in range(1, self.w + 1):
            for z in range(1, self.d + 1):
                marked[x][z] += marked[x - 1][z] + marked[x][z - 1] - marked[x - 1][z - 1]
        self.sums = marked

    def any(self, area):
        x0, z0 = max(area[0] - self.x, 0), max(area[1] - self.z, 0)
        x1, z1 = min(area[2] - self.x + 1, self.w), min(area[3] - self.z + 1, self.d)
        if x0 >= x1 or z0 >= z1:
            return False
        return self.sums[x1][z1] - self.sums[x0][z1] - self.sums[x1][z0] + self.sums[x0][z0] > 0


def shift(box, x, z):
    return box[0] + x, box[1], box[2] + z, box[3] + x, box[4], box[5] + z


def clash(first, second):
    """Two claims clash when they share land, or when one is an annex that would stop being separate."""
    (box, link), (other, other_link) = first, second
    return dp.overlap(dp.flat(box), dp.flat(other)) or (
        "road" in (link, other_link) and dp.touch(dp.flat(box), dp.flat(other)))


class Search:
    """Everything known about the district while looking for a place for one building after another."""

    def __init__(self, district, state, hazards, declined, needs):
        # Sorted, so the order in a file or save never changes an answer or its notice.
        self.district = district = {**district, **{key: sorted(district[key], key=lambda part: part["id"])
                                                   for key in ("roads", "existing")}}
        self.state = state = {**state, **{key: dict(sorted(state[key].items())) for key in ("plots", "proposals")}}
        self.declined = [item for item in declined if item["home"] == district["id"]]
        self.catalog = dp.catalog_of(district)[0]
        self.bounds = dp.flat(district["bounds"])
        # Several unsafe areas may share an id, and every one of them counts.
        areas = sorted({(item["id"], tuple(item["area"])) for item in hazards})
        shared = Counter(name for name, _ in areas)
        self.hazards = {f"unsafe area {name}" + (f" at {area}" if shared[name] > 1 else ""): area for name, area in areas}
        self.claims = {}  # Land given to earlier needs in this report, as a box and the link of a new plot.
        self.needs = [need for need in needs if need not in state["settlement"]["entries"]]
        plots = state["plots"]
        home = [plots[name]["area"] for name in dp.grouped(plots, ["home"])]
        self.steps = dp.road_steps(district, state, home, self.hazards.values())
        self.reached = dp.grouped(plots, ["home", *(name for name, plot in plots.items()
                                                    if plot["link"] == "road" and self.distance(plot["area"]) is not None)])
        problems = {name: self.problem(state, name, plot) for name, plot in state["proposals"].items()}
        self.waiting = {name: state["proposals"][name] for name, text in problems.items() if not text}
        self.outdated = [f"proposal {name}: cannot be approved now, {text}" for name, text in problems.items() if text]

    def problem(self, state, name, plot):
        """Return why the player could not approve a proposal, or None."""
        found = next((text for level, text in dp.check_new_plot(self.district, state, name, plot) if level == BLOCK), None)
        if not found and any(dp.overlap(plot["area"], area) for area in self.hazards.values()):
            found = f"{name} is in an unsafe area"
        if not found and plot["link"] == "road" and self.distance(plot["area"]) is None:
            found = f"{name} can only be reached through an unsafe area"
        return found

    def owner(self, plot):
        """Return the need that a plot was requested for, or None. Its name tells."""
        return next((need for need in self.needs if re.fullmatch(re.escape(need) + r"_plot(_\d+)?", plot)), None)

    def distance(self, area):
        return dp.nearest(self.steps, area, self.district["road_width"])

    def standing(self):
        """Return buildings, equipment and earlier suggestions by name."""
        settlement = self.state["settlement"]
        found = {f"building {name}": sp.body_of(settlement, self.catalog, name) for name in settlement["entries"]}
        found |= {f"player equipment {name}": tuple(item["box"]) for name, item in settlement["equipment"].items()}
        return found | {f"land suggested for {name}": box for name, (box, _) in self.claims.items()}

    def refused(self, need):
        """Return the land the player declined for this need of this district."""
        areas = sorted({tuple(item["area"]) for item in self.declined if item["need"] == need})
        return {f"land the player declined ({number})": area for number, area in enumerate(areas, 1)}

    def turned(self, blueprint):
        """Return each rotation with its body, clearance and door paths, starting at 0, 0."""
        return [(turn, *bc.place({"at": [0, 0, 0], "rotation": turn}, blueprint)) for turn in (0, 90, 180, 270)]

    def doors(self, blueprint, paths, x, z):
        """Name a free road for each door that needs one, and count the doors without."""
        equipment, named, missing = self.state["settlement"]["equipment"].values(), {}, 0
        for door in blueprint["doors"]:
            if door["needs_path"]:
                path = shift(paths[door["id"]], x, z)
                road = next((road["id"] for road in self.district["roads"] if bc.inside(path, road["box"])), None)
                if road and not any(bc.overlaps(path, item["box"]) for item in equipment) and not any(
                        dp.overlap(dp.flat(path), area) for area in self.hazards.values()):
                    named[door["id"]] = road
                else:
                    missing += 1
        return named, missing

    def on_plot(self, blueprint, area, need):
        """Return the best place on one plot, or None and the reason."""
        standing = self.standing()
        hard = {name: dp.flat(box) for name, box in standing.items()} | self.hazards | self.refused(need)
        grid, best, fits, blockers = Grid(self.bounds, hard.values()), None, False, set()
        near = standing | {f"existing structure {part['id']}": part["box"] for part in self.district["existing"]}
        for turn, body, keep, paths in self.turned(blueprint):
            w, d = body[3], body[5]
            for x in range(area[0], area[2] - w + 1):
                for z in range(area[1], area[3] - d + 1):
                    fits, place = True, (x, z, x + w, z + d)
                    if grid.any(place):
                        blockers |= {name for name, other in hard.items() if dp.overlap(place, other)}
                        continue
                    named, missing = self.doors(blueprint, paths, x, z)
                    space = shift(keep, x, z)
                    tight = sum(bc.overlaps(space, box) for box in near.values())
                    score = missing, tight, x, z, turn
                    if best is None or score < best[0]:
                        best = score, {"at": [x, 0, z], "rotation": turn, "paths": named}, shift(body, x, z)
        if best:
            return best, None
        if not fits:
            return None, f"too small for {blueprint['size'][0]} by {blueprint['size'][2]} blocks"
        return None, "no free spot because of " + ", ".join(sorted(blockers))

    def new_lot(self, blueprint, link, need):
        """Return the best new lot of one kind, or None and the reasons."""
        plots = {f"plot {name}": tuple(plot["area"]) for name, plot in self.state["plots"].items()}
        roads = {f"road {road['id']}": dp.flat(road["box"]) for road in self.district["roads"]}
        pending = {f"proposal {name}": tuple(plot["area"]) for name, plot in self.state["proposals"].items()}
        hard = {f"existing structure {part['id']}": dp.flat(part["box"]) for part in self.district["existing"]}
        hard |= roads | plots | self.hazards | {name: dp.flat(box) for name, box in self.standing().items()}
        hard |= pending | self.refused(need)
        reached = [self.state["plots"][name]["area"] for name in sorted(self.reached)]
        # An annex must stay separate whatever the player accepts first. So a new annex touches nothing, and a lot
        # beside the district does not touch an annex that is still pending or was suggested to an earlier need.
        if link == "road":
            apart = plots | pending | {f"land suggested for {name}": dp.flat(box) for name, (box, _) in self.claims.items()}
        else:
            apart = {f"pending annex {name}": tuple(plot["area"]) for name, plot in self.waiting.items()
                     if plot["link"] == "road"}
            apart |= {f"land suggested for {name}": dp.flat(box) for name, (box, kind) in self.claims.items() if kind == "road"}
        near = Grid(self.bounds, reached if link == "beside" else roads.values())
        grid, best, blockers, cut = Grid(self.bounds, hard.values()), None, set(), False
        for turn, body, keep, paths in self.turned(blueprint):
            w, d = body[3], body[5]
            for x in range(self.bounds[0], self.bounds[2] - w + 1):
                for z in range(self.bounds[1], self.bounds[3] - d + 1):
                    space = dp.flat(shift(keep, x, z))
                    if not near.any((space[0] - 1, space[1] - 1, space[2] + 1, space[3] + 1)):
                        continue
                    place = x, z, x + w, z + d
                    if grid.any(place):
                        blockers |= {name for name, other in hard.items() if dp.overlap(place, other)}
                        continue
                    lot, tight = self.trim(place, space, hard)
                    if not any(dp.touch(lot, area) for area in (reached if link == "beside" else roads.values())):
                        continue
                    touched = {name for name, area in apart.items() if dp.touch(lot, area)}
                    if touched:
                        blockers |= touched
                        continue
                    far = self.distance(lot) if link == "road" else 0
                    if far is None:
                        cut = True
                        continue
                    named, missing = self.doors(blueprint, paths, x, z)
                    score = missing, tight, far, x, z, turn
                    if best is None or score < best[0]:
                        best = score, {"at": [x, 0, z], "rotation": turn, "paths": named}, lot
        if best:
            return best, []
        reasons = ["the land along the road cannot be reached from the district"] if cut else []
        if blockers:
            reasons.append("no free lot because of " + ", ".join(sorted(blockers)))
        return None, reasons or ["the district has no road" if link == "road" and not roads else "no lot is large enough"]

    def trim(self, place, space, hard):
        """Give the lot its clearance, except where something is in the way. Count what makes it tight."""
        lot = [max(space[0], self.bounds[0]), max(space[1], self.bounds[1]),
               min(space[2], self.bounds[2]), min(space[3], self.bounds[3])]
        tight = int(tuple(lot) != space)
        for name, other in hard.items():
            if dp.overlap(lot, other):
                if other[2] < place[0]:
                    lot[0] = other[2] + 1
                elif other[0] > place[2]:
                    lot[2] = other[0] - 1
                elif other[3] < place[1]:
                    lot[1] = other[3] + 1
                else:
                    lot[3] = other[1] - 1
                tight += not name.startswith(("road ", "plot "))
        return tuple(lot), tight

    def attempt(self, actions):
        """Try actions on a copy and return the warnings, or None and the refusal."""
        after, found = dp.replay(self.district, actions, deepcopy(self.state))
        refused = [text for level, text in found if level == BLOCK]
        if refused:
            return None, refused[0]
        for name, plot in self.waiting.items():  # Accepting this must not spoil what already waits for the player.
            text = self.problem(after, name, plot)
            if text:
                return None, f"it would spoil proposal {name}, {text}"
        return [text.split(": ", 1)[1] for _, text in found], None


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode("utf8")).hexdigest()[:16]


def answer(search, need):
    """Return the report for one need. Each option still carries its claim."""
    district, state, name = search.district, search.state, need["id"]
    plots, settlement = state["plots"], state["settlement"]
    report = {"result": None, "options": [], "rejected": []}

    def done(result, text):
        return {**report, "result": result, "summary": text}

    blueprint = search.catalog.get(need["blueprint"])
    if not blueprint or "where" in blueprint:
        return done("invalid", f"{need['blueprint']} is not a known building")
    if need["revision"] != blueprint["revision"]:
        return done("invalid", f"{need['blueprint']} has revision {blueprint['revision']}, not {need['revision']}")
    if name in settlement["entries"]:
        stands = settlement["entries"][name]["blueprint"]
        if stands != need["blueprint"]:
            return done("changed", f"{name} already stands as {stands}. Replacing it is not supported")
        return done("planned", f"{name} already stands or is being built")
    used = {*plots, *settlement["equipment"], *state["proposals"],
            *(part["id"] for part in (*district["roads"], *district["existing"]))}
    if not bc.NAME.fullmatch(name) or name in used:
        return done("invalid", f"{name} is not a new valid id")
    place = {"do": "place", "id": name, "blueprint": need["blueprint"], "revision": blueprint["revision"],
             "skip": blueprint["optional_stages"]}
    report["rejected"] += search.outdated

    def offer(kind, before, best, claim, governor_may_send):
        """Keep an option only if the real rules accept it from start to end."""
        then = {**place, **best[1]}
        warnings, refused = search.attempt([*before, then])
        if refused:
            report["rejected"].append(f"{kind}: {refused}")
            return False
        report["options"].append({"kind": kind, "send": before[:1] if governor_may_send else [], "then": then,
                                  "warnings": warnings, "claim": claim})
        return not warnings

    # A request of this need that still waits must not be repeated, as long as the building still fits on it.
    for other, plot in search.waiting.items():
        if search.owner(other) == name:
            best, reason = search.on_plot(blueprint, plot["area"], name)
            if best:
                search.claims[name] = best[2], None
                return done("waiting", f"{other} already waits for the player")
            report["rejected"].append(f"proposal {other}: {reason}")

    clean, kept = False, []
    for own in (True, False):
        for opened, kind in ((True, "place"), (False, "open_reserve")):
            found = []
            for other, plot in plots.items():
                if clean or plot["open"] != opened or (search.owner(other) == name) != own:
                    continue
                if search.owner(other) not in (None, name):
                    kept.append(f"plot {other}: kept for {search.owner(other)}")
                    continue
                if other not in search.reached:
                    report["rejected"].append(f"plot {other}: the road is blocked")
                    continue
                best, reason = search.on_plot(blueprint, plot["area"], name)
                if reason:
                    report["rejected"].append(f"plot {other}: {reason}")
                else:
                    found.append((best[0], other, best))
            for _, other, best in sorted(found, key=lambda item: item[:2])[:1]:
                before = [] if opened else [{"do": "open", "id": other, "by": "player"}]
                clean = offer(kind, before, best, (best[2], None), False)
    report["rejected"] += kept
    if not clean:
        for other, plot in search.waiting.items():
            if search.owner(other) is None:
                best, _ = search.on_plot(blueprint, plot["area"], name)
                if best:
                    search.claims[name] = best[2], None
                    report["options"] = []
                    return done("waiting", f"proposal {other} already waits for the player and has room for {name}")
    number, lot_name = 1, f"{name}_plot"
    while lot_name in used or lot_name in search.needs:
        number += 1
        lot_name = f"{name}_plot_{number}"
    for link, kind in (("beside", "propose_beside"), ("road", "propose_annex")):
        if clean:
            break
        best, reasons = search.new_lot(blueprint, link, name)
        report["rejected"] += [f"{kind}: {reason}" for reason in reasons]
        if best:
            before = [{"do": "propose", "id": lot_name, "link": link, "area": list(best[2]), "by": "governor"},
                      {"do": "approve", "id": lot_name, "by": "player"}, {"do": "open", "id": lot_name, "by": "player"}]
            x0, z0, x1, z1 = best[2]
            box = x0, district["bounds"][1], z0, x1, district["bounds"][4], z1
            clean = offer(kind, before, best, (box, link), True)
    if not report["options"]:
        return done("no_viable_lot", f"no viable lot for {name}")
    report["options"].sort(key=lambda option: len(option["warnings"]))  # Stable, so the search order breaks ties.
    search.claims[name] = report["options"][0]["claim"]
    return done("options", f"best option for {name}: {report['options'][0]['kind']}")


def check_input(given, district):
    bc.fields(given, INPUT, "governor input")
    for need in given["needs"]:
        bc.fields(need, {"id", "blueprint", "revision", "priority"}, "need")
    for item in given["hazards"]:
        bc.fields(item, {"id", "area"}, "hazard")
    for item in given["declined"]:
        bc.fields(item, {"home", "need", "area"}, "declined request")
    for item in given["asked"]:
        bc.fields(item, {"home", "need", "notice"}, "earlier notice")
    problems = dp.check_district(district)
    if any(not dp.valid_area(item["area"]) for item in (*given["hazards"], *given["declined"])):
        problems.append("governor input has an invalid area")
    if any(type(need["priority"]) is not int for need in given["needs"]):
        problems.append("governor input has an invalid priority")
    return problems


def study(district, state, given):
    """Return one report per need, most urgent first. Neither the district nor its state is changed."""
    problems = check_input(given, district) or dp.check_plots(district, state) or sp.check_state(
        state["settlement"], *dp.catalog_of(district)) or dp.check_buildings(district, state)
    if problems:
        raise ValueError("; ".join(problems))
    unique, repeated, unclear = {}, [], set()
    for need in sorted(given["needs"], key=lambda need: (need["priority"], need["id"])):
        if need["id"] not in unique:
            unique[need["id"]] = need
        elif need == unique[need["id"]]:
            repeated.append(need["id"])
        else:
            unclear.add(need["id"])
    search, reports = Search(district, state, given["hazards"], given["declined"], list(unique)), {}
    for name, need in unique.items():
        reports[name] = answer(search, need) if name not in unclear else {
            "result": "invalid", "options": [], "rejected": [], "summary": f"{name} is listed with different details"}
    for name, report in reports.items():
        # An alternative must not take what is the best place for another need.
        for option in report["options"][1:]:
            other = next((other for other, claim in search.claims.items() if other != name and clash(option["claim"], claim)), None)
            if other:
                report["options"].remove(option)
                report["rejected"].append(f"alternative {option['kind']}: kept for {other}")
        for option in report["options"]:
            del option["claim"]
    seen = {(item["home"], item["need"], item["notice"]) for item in given["asked"]}
    result = []
    for name, report in reports.items():
        need, home = unique[name], district["id"]
        # The notice covers the answer and the exact blueprint. Reasons count only when there is nothing to offer.
        notice = digest([home, name, need["blueprint"], search.catalog.get(need["blueprint"]), report["result"],
                         report["summary"], report["options"] or report["rejected"]])
        result.append({"home": home, "need": name, **report, "notice": notice, "notify": (home, name, notice) not in seen})
    return result + [{"home": district["id"], "need": name, "result": "duplicate", "options": [], "rejected": [],
                      "summary": f"{name} is listed more than once", "notice": None, "notify": False} for name in repeated]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("inputs", type=Path, nargs="*", help="Governor input files, by default all examples")
    parser.add_argument("--json", action="store_true", help="Print the full reports")
    args = parser.parse_args(argv)
    folder = Path(__file__).with_name("blueprints")
    for path in args.inputs or sorted((folder / "governor").glob("*.json")):
        given = json.loads(path.read_text(encoding="utf8"))
        district = json.loads((folder / "districts" / f"{given['district']}.json").read_text(encoding="utf8"))
        state, _ = dp.replay(district, district["steps"])
        try:
            reports = study(district, state, given)
        except ValueError as error:
            print(f"BLOCK {path.stem}: {error}")
            return 1
        if args.json:
            print(json.dumps({path.stem: reports}, indent=2))
            continue
        print(path.stem)
        for report in reports:
            print(f"  {report['result']}: {report['summary']}{'' if report['notify'] else ' (already notified)'}")
            for option in report["options"]:
                print(f"    {option['kind']} at {option['then']['at']}, {len(option['warnings'])} warnings")
            for reason in report["rejected"]:
                print(f"    not {reason}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
