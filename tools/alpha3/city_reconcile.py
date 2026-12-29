"""Joins the strict and the owner report of one kept job log of alpha3-city-home.sh, place by place. No game, no save. Read-only.

    city_reconcile.py run.txt

The two reports count different things. The strict one, explore_places.py, covers the 81 chunks of the site and the explored land around
it. The owner report, tile_owner.py, covers the site only, knows more of the game's own acts, and looks at magma in the saves. So:
1 For the site both must judge the same places. If a sum differs, nothing here is trusted.
2 For the land, which the owner report never looked at, the strict report still lists each place that is not natural, with the block
  before, its history and up to six materials near it. That decides it as far as a log can:
    LOST, ALTERED  a building block is gone or has other values
    CAUSE OPEN     the history is missing or has a step without a rule
    MAGMA?         water that became a bubble column. Only the saves show the block below
    SIDES          connections that adapted to blocks that did not change. SIDES? if the log cannot show that
    LAND           a proven act, and no fluid came in
    NO MATERIAL    a proven fluid, and nothing near it is building material
    MINE WOOD?     a proven fluid, and only blocks that mines use too. A hint
    MATERIAL?      a proven fluid near other building material, or its surroundings were not listed in full
3 Each BETWEEN place is shown with the blocks that no structure owns.

Exit 1 a building block was lost or a room may be flooded, 2 something is open, 0 nothing is. The strict verdict stays as it is, and no exit is a release.
"""
import ast
from collections import Counter
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import re
import sys

import explore_check
import explore_far_check
from explore_interiors import AREA, CUT, MINESHAFT, NEAR, PLACE, TOTAL, check_connections, kind_of, material
from explore_places import name
from explore_triage import AREAS, FLUIDS, PREFIX, STEPS
from home_check import GRASS
from structure_trace import SEEN, effect
import tile_owner

COUNTS = re.compile(r"  NATURAL (\d+)  BUILDING (\d+)  UNRESOLVED (\d+)$")
OWNERS = re.compile(r"=== OWNERS, copy (\d) to (\d)$")
VIEW = re.compile(r"(?:^|; )(north .+?); in ([^;]+)")
VERDICT = re.compile(r"(HOME|CITY) (FAIL|INCOMPLETE) (.+)$")
KNOWN = "Changed blocks may be damage", "Changed blocks without a proven cause"
BLOCKS = re.compile(r"\d+ other blocks changed, ")
RESULTS = "INSIDE", "BETWEEN", "STRUCTURE", "UNKNOWN", "OPEN", "LOST", "ALTERED", "LOOK", "LAND", "SIDES"
NATURAL = ", natural and far from any building"
SITE, LAND = AREAS
SETTLED = "SIDES", "LAND", "NO MATERIAL"


def read(text):
    """Return the strict places and natural counts by step and area, the owner reports by step, the eaten grass, the verdicts and problems."""
    strict, natural, owners, eaten, verdicts, problems = {}, {}, {}, set(), [], []
    where = step = total = None
    for line in (PREFIX.sub("", line) for line in text.splitlines()):
        if match := GRASS.search(line):
            eaten.add(tuple(map(int, match.groups())))
        if match := AREA.match(line):
            where, step = ((int(match[1]), int(match[2])), match[3]), None
            if where in strict:
                problems.append(f"The log holds the strict report of {where} twice")
            strict[where] = {}
        elif match := OWNERS.match(line):
            where, step = None, (int(match[1]), int(match[2]))
            owners[step] = {"rows": {}, "total": None, "blocks": None}
        elif match := TOTAL.match(line):
            total, where = (int(match[1]), int(match[2])), None
        elif match := VERDICT.match(line):
            verdicts.append(match.groups())
        elif where and (match := COUNTS.match(line)):
            natural[where] = int(match[1])
        elif where and (match := PLACE.match(line)):
            strict[where][tuple(map(int, match.groups()[1:4]))] = match[1], *match.groups()[4:]
        elif step and line.startswith(tile_owner.SUM):
            owners[step]["total"] = Counter(ast.literal_eval(line[len(tile_owner.SUM):]))
        elif step and (match := tile_owner.BLOCKS.match(line)):
            owners[step]["blocks"] = int(match[1]), int(match[2])
        elif step and (match := tile_owner.LINE.match(line)):
            owners[step]["rows"][tuple(map(int, match.groups()[1:4]))] = match[1], match[7]
    found = Counter(row[0] for rows in strict.values() for row in rows.values())
    if strict.keys() != {(step, area) for step in STEPS for area in AREAS} or strict.keys() != natural.keys():
        problems.append("The log does not hold the strict report of both steps and areas")
    if total != (found["BUILDING"], found["UNRESOLVED"]):
        problems.append(f"The strict report lists {found['BUILDING']} and {found['UNRESOLVED']} places, but its sum says {total}")
    if owners.keys() != set(STEPS) or any(part["total"] is None or part["blocks"] is None for part in owners.values()):
        problems.append("The log does not hold the complete owner report of both steps")
    return strict, natural, owners, eaten, verdicts, problems


def check_site(step, rows, natural, owner):
    """Both reports read the same saves with the same natural rules, so every sum must agree. Return what does not."""
    total, problems = owner["total"], []
    listed, calm = sum(total[key] for key in RESULTS), sum(count for key, count in total.items() if key.endswith(NATURAL))
    for word, a, b in (("not natural", len(rows), listed), ("natural", natural, calm)):
        if a != b:
            problems.append(f"Copy {step[0]} to {step[1]}, site: the strict report has {a} {word} places, the owner report {b}")
    if stray := sorted(owner["rows"].keys() - rows.keys()):
        problems.append(f"Copy {step[0]} to {step[1]}, site: the owner report lists {len(stray)} places that the strict one does not, first {stray[0]}")
    return problems


def cause(pos, before, after, history, eaten):
    if pos in eaten and history == "none" and (name(before), name(after)) == ("minecraft:grass_block", "minecraft:dirt"):
        return "a sheep ate the grass", ""
    return tile_owner.cause(before, after, history)


def decide(pos, row, places, keys, eaten):
    """The class of one place outside the site, and why."""
    verdict, before, after, note, history = row
    kind = effect(before, after)
    if kind in ("LOST", "ALTERED"):
        return kind, note
    if kind_of(before, after) == "bubble":
        return "MAGMA?", "only the saves show the block below"
    proven, problem = cause(pos, before, after, history, eaten)
    if not proven:
        return "CAUSE OPEN", f"{problem}. Fits: {tile_owner.fits(before, after)}"
    if kind == "SIDES":
        with redirect_stdout(StringIO()) as out:
            adapted = check_connections([(pos, row)], places, keys)["ADAPTED"]
        return ("SIDES", proven) if adapted else ("SIDES?", out.getvalue().splitlines()[0].rpartition("; ")[2])
    if name(after) not in FLUIDS:
        return "LAND", proven
    near = NEAR.search(note)
    if verdict == "UNRESOLVED" or not near:
        return "MATERIAL?", f"{proven}, the log does not list what is near it"
    near = set(near[1].split(", "))
    built = {block for block in near if material(block)}
    if built - MINESHAFT or len(near) >= CUT:
        return "MATERIAL?", f"{proven}, near {', '.join(sorted(built or near))}"
    return ("MINE WOOD?", f"{proven}, near {', '.join(sorted(built))}") if built else ("NO MATERIAL", proven)


def show_between(pos, row, text):
    """What the owner report saw from this place. Material without an owner is the reason for BETWEEN."""
    print(f"  BETWEEN {pos}: {row[1]} to {row[2]}; history {row[4]}")
    print(f"    strict report: {row[0]}, {row[3]}")
    print(f"    owner report: {text}")
    view = VIEW.search(text)
    seen = [match.groups() + (part.split(" ")[0],) for part in view[1].split(", ") if (match := SEEN.match(part))] if view else []
    free = [(side, block, own) for block, own, side in seen if own and not own.startswith("minecraft:")]
    floor = min(box[1] for box in explore_check.BOXES)
    print(f"    without a Minecraft structure as owner: {', '.join(f'{side} {block} ({own})' for side, block, own in free) or 'none read'}; "
          f"{floor - pos[1]} blocks below the lowest known room floor")
    mod = any(own != "unknown" for _, _, own in free)
    print("    " + ("A block of a mod is in sight. A person should look here" if mod else
                    f"No such block in sight, so the reason is the structure around it: {view[2] if view else 'not read'}" if not free else
                    "Only blocks of Minecraft itself. Their owner stays open, but no block changed there"))


def judge(text):
    strict, natural, owners, eaten, verdicts, problems = read(text)
    lost = open_places = 0
    keys = set().union(*map(explore_check.area, {0, *(east for trip in explore_far_check.TRIPS.values() for east in trip)}))
    if not problems:
        for step in STEPS:
            rows, owner = strict[step, SITE], owners[step]
            wrong = check_site(step, rows, natural[step, SITE], owner)
            problems += wrong
            total = owner["total"]
            verdict = Counter(row[0] for row in rows.values())
            print(f"--- Copy {step[0]} to {step[1]}, {SITE}: strict {natural[step, SITE]} natural, {verdict['BUILDING']} BUILDING, {verdict['UNRESOLVED']} UNRESOLVED")
            print("  owner report on the same places:", {key: total[key] for key in RESULTS if total[key]}, f"causes open {total['cause open']}")
            print(f"  building blocks lost {owner['blocks'][0]}, altered {owner['blocks'][1]}. " + ("SUMS DIFFER" if wrong else "All sums agree"))
            lost += owner["blocks"][0] + total["LOOK"] + total["INSIDE"]
            open_places += total["cause open"] + sum(total[key] for key in ("BETWEEN", "UNKNOWN", "OPEN", "ALTERED"))
            for pos, (result, note) in sorted(owner["rows"].items()):
                if result == "BETWEEN" and pos in rows:
                    show_between(pos, rows[pos], note)

            rows = strict[step, LAND]
            verdict = Counter(row[0] for row in rows.values())
            print(f"--- Copy {step[0]} to {step[1]}, {LAND}: strict {natural[step, LAND]} natural, {verdict['BUILDING']} BUILDING, "
                  f"{verdict['UNRESOLVED']} UNRESOLVED. The owner report did not look here")
            places, found = strict[step, SITE] | rows, {}
            for pos, row in sorted(rows.items()):
                kind, why = decide(pos, row, places, keys, eaten)
                found.setdefault(kind, []).append((pos, row, why))
            for kind, group in sorted(found.items()):
                print(f"  {kind}: {len(group)}, before: {dict(Counter(row[0] for _, row, _ in group))}")
                for pos, row, why in group if kind not in SETTLED else ():
                    print(f"    {pos}: {row[1]} to {row[2]}; {why}; history {row[4]}")
            lost += len(found.get("LOST", ()))
            open_places += sum(len(group) for kind, group in found.items() if kind not in SETTLED and kind != "LOST")
    others = [row for row in verdicts if not row[2].startswith(KNOWN) and not BLOCKS.match(row[2])]
    for label, word, line in others:
        print(f"OTHER REASON IN THE STRICT VERDICT: {label} {word} {line}")
    for problem in problems:
        print("MISSING", problem)
    print(f"RECONCILED: {lost} places may be damage, {open_places} open, {len(others)} other reasons, {len(problems)} gaps in the evidence")
    print("DIAGNOSIS ONLY. The strict verdict stays FAILED. RELEASE: BLOCKED")
    return 1 if lost else 2 if open_places or others or problems else 0


if __name__ == "__main__":
    raise SystemExit(judge(Path(sys.argv[1]).read_text(encoding="utf-8-sig", errors="replace")))
