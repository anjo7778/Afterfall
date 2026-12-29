"""Sort the changed blocks of an exploration run: proven ticks of the game, places to look at, and open ones. A diagnosis only.

It never changes the strict verdict, and a proven cause is not a waiver. Three classes:
PROVEN  The recorder saw the game's own code write exactly the saved state, and the change has the only shape this code can make:
        LeavesBlock.tick   the same leaves, only their distance to a log differs
        FlowingFluid       air and flowing fluid change into each other. It never removes a source or turns water into lava
LOOK    Possible damage: any other block than before, or a fluid change that flowing cannot make, such as a lost source
OPEN    Everything else, also what the report does not show in full

report FILE  Read a kept report of explore_change_check.py or explore_limit_trial.py, or a GitHub job log with it. No game, no save.
             The report lists the five most frequent changes and causes of a group, but not which belong together. Of T places, P
             with a fitting change and C with a fitting cause, at least P + C - T have both. Only those count as PROVEN.
saves ROOT   Judge each place itself, in a stopped game directory. For the next run that is due anyway. Requires nbtlib 2.0.4.

Exit 1 there are places to look at, 2 none, but something is open or missing, 0 every change is proven. No exit is a release.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import entity_life
from explore_change_check import kind_of

AIR = {"minecraft:air", "minecraft:cave_air"}
FLUIDS = {"minecraft:water", "minecraft:lava"}
CAUSES = {"LeavesBlock.tick": "leaves", "FlowingFluid.tick": "fluid", "FlowingFluid.spreadTo": "fluid"}
OTHER = "OTHER BLOCK"
AREAS = "the site", "the explored land around it"
STEPS = (1, 2), (2, 3)
SHOWN = 60

PREFIX = re.compile(r"^(?:[^\t]*\t[^\t]*\t)?\ufeff?(?:\d{4}-\d\d-\d\dT\S+Z )?")  # Of a downloaded job log.
STRICT = re.compile(r"INCOMPLETE Copy (\d) to (\d): (\d+) blocks changed in (.+?), (\d+) of them sculk")
STEP = re.compile(r"--- Evidence, copy (\d) to (\d)$")
RECORD = re.compile(r"Entity record .* block record (.+)$")
AREA = re.compile(r"In (.+):$")
TOTAL = re.compile(r"Changed blocks (\d+) ")
GROUP = re.compile(r"  (\d+)x (same block, other properties|fluid or air|OTHER BLOCK), evidence (\w+), first at ")
CAUSE = re.compile(r"    (\d+)x from (.+)$")
PAIR = re.compile(r"    (\d+)x (.+?) to (.+)$")
PLACE = re.compile(r"  \((-?\d+), (-?\d+), (-?\d+)\): (.+?) to (.+), evidence (\w+)$")


def shape(before, after):
    """leaves or fluid if that code can make this change, suspect if it is a fluid change that flowing cannot make, else None."""
    (a, old), (b, new) = map(entity_life.state, (before, after))
    if a == b and a.endswith("_leaves"):
        return "leaves" if all(value.startswith("distance=") for value in set(old) ^ set(new)) else None
    if {a, b} <= AIR | FLUIDS and {a, b} & FLUIDS:
        if a in FLUIDS and ("level=0" in old or b in FLUIDS and a != b):
            return "suspect"
        return "fluid" if b != "minecraft:cave_air" else None
    return None


def must_look(before, after):
    return kind_of(before, after) == OTHER or shape(before, after) == "suspect"


def family(cause):
    return CAUSES.get((cause or "").split(">")[0])


class Result:
    """The changed blocks of one area between two copies."""

    def __init__(self, total=0):
        self.total, self.proven, self.look, self.places, self.open = total, 0, 0, [], Counter()
        self.notes = Counter()

    def note(self, before, after, count):
        (a, _), (b, new) = map(entity_life.state, (before, after))
        self.notes["new water or lava in an empty place. The cause may be proven, but a flooded room would look the same"] += (
            count * (a in AIR and b in FLUIDS))
        self.notes["leaves that would now decay in a normal game, where random ticks are on"] += (
            count * (shape(before, after) == "leaves" and {"distance=7", "persistent=false"} <= set(new)))


def from_group(result, count, kind, evidence, pairs, causes, listed=0):
    """Add one group of the report. Only what must be true for any assignment of causes to changes counts as proven.
    listed is the number of suspect changes of this group in the list of places, which can show more than the frequent ones."""
    for number, before, after in pairs:
        result.note(before, after, number)
    if kind == OTHER:
        result.look += count
        return
    shapes, seen = Counter(), Counter()
    for number, before, after in pairs:
        shapes[shape(before, after)] += number
    for number, cause in causes:
        seen[family(cause)] += number
    proven = sum(max(0, shapes[name] + seen[name] - count) for name in ("leaves", "fluid")) if evidence == "recorded" else 0
    suspect = max(shapes["suspect"], listed)
    result.proven += proven
    result.look += suspect
    if rest := count - proven - suspect:
        result.open[f"{kind}, evidence {evidence}. Of the whole group, at least {shapes['leaves'] + shapes['fluid']} have a natural shape"] += rest


def read_report(text):
    """Return the result of each step and area, and what is missing or contradicts itself."""
    lines = [PREFIX.sub("", line) for line in text.splitlines()]
    starts = [i for i, line in enumerate(lines) if line.startswith("=== EVIDENCE ONLY")]
    if not starts:
        return {}, ["No evidence section found"]
    strict, problems, found = {}, [], {}
    for line in lines[:starts[-1]]:
        if match := STRICT.match(line):
            strict[(int(match[1]), int(match[2])), match[4]] = int(match[3])
    step = area = group = None
    groups = {}
    for line in lines[starts[-1] + 1:]:
        if line.startswith("=== END OF EVIDENCE"):
            break
        if match := STEP.match(line):
            step, area = (int(match[1]), int(match[2])), None
        elif match := RECORD.match(line):
            if not match[1].startswith("complete"):
                problems.append(f"Copy {step}: the block record is {match[1]}")
        elif match := AREA.match(line):
            area = (step, match[1]) if match[1] in AREAS else None
        elif area and (match := TOTAL.match(line)):
            found[area], groups[area] = Result(int(match[1])), []
        elif area in found:
            if match := GROUP.match(line):
                group = int(match[1]), match[2], match[3], [], []
                groups[area].append(group)
            elif match := CAUSE.match(line):
                group[4].append((int(match[1]), match[2]))
            elif match := PAIR.match(line):
                group[3].append((int(match[1]), match[2], match[3]))
            elif match := PLACE.match(line):
                pos, before, after = tuple(map(int, match.groups()[:3])), match[4], match[5]
                if must_look(before, after):
                    found[area].places.append((pos, before, after, match[6]))
    else:
        problems.append("The end of the evidence section is missing")
    for key in ((step, area) for step in STEPS for area in AREAS):
        if key not in found:
            problems.append(f"Copy {key[0]}, {key[1]}: not in the report")
            continue
        result = found[key]
        for group in groups[key]:
            from_group(result, *group, sum(shape(a, b) == "suspect" and (kind_of(a, b), evidence) == group[1:3]
                                           for _, a, b, evidence in result.places))
        if not result.total == sum(group[0] for group in groups[key]) == strict.get(key, 0):
            problems.append(f"Copy {key[0]}, {key[1]}: the numbers of the evidence and of the strict check differ")
    return found, problems


def judge_places(old, new, keys, record):
    """The same classes from the saved chunks and the record of the game, for each place itself."""
    import growth_check
    import save_check

    result = Result()
    for key in sorted(keys & old.keys() & new.keys()):
        if old[key] == new[key]:
            continue
        chunks = [save_check.parse(side[key]) for side in (old, new)]
        if growth_check.block_states(chunks[0]) == growth_check.block_states(chunks[1]):
            continue
        left, right = map(save_check.decode, chunks)
        for y in sorted(left.keys() | right.keys()):
            a, b = (side.get(y, lambda i: "no section") for side in (left, right))
            for i in range(4096):
                before, after = a(i), b(i)
                if before == after:
                    continue
                pos = 16 * key[0] + i % 16, 16 * y + i // 256, 16 * key[1] + i // 16 % 16
                state, cause = record.get(pos, (None, None))
                seen, kind = state == entity_life.state(after), shape(before, after)
                result.total += 1
                result.note(before, after, 1)
                if seen and kind in ("leaves", "fluid") and family(cause) == kind:
                    result.proven += 1
                elif must_look(before, after):
                    result.look += 1
                    result.places.append((pos, before, after, f"recorded from {cause}" if seen else "none"))
                else:
                    result.open[f"{entity_life.state(before)[0]}, shape {kind}, cause {cause if seen else 'none'}"] += 1
    return result


def read_saves(root):
    import explore_change_check
    import explore_check
    import explore_far_check
    import save_check

    found, problems = {}, []
    site = explore_check.area(0)
    land = set().union(*map(explore_check.area, {east for trip in explore_far_check.TRIPS.values() for east in trip})) - site
    for step in STEPS:
        copies = [root / "copies" / str(number) for number in step]
        if not all((copy / "level.dat").is_file() for copy in copies):
            problems.append(f"Copy {step}: one of them is missing")
            continue
        old, new = map(save_check.full_chunks, copies)
        record, problem = explore_change_check.read_blocks(root, step[1])
        if problem:
            problems.append(f"Copy {step}: the block record is {problem}")
        for area, keys in zip(AREAS, (site, land)):
            found[step, area] = judge_places(old, new, keys, record)
    return found, problems


def show(found, problems):
    for (step, area), result in found.items():
        print(f"--- Copy {step[0]} to {step[1]}, {area}: {result.total} changed  PROVEN {result.proven}  LOOK {result.look}  "
              f"OPEN {sum(result.open.values())}")
        for text, count in result.open.most_common(10):
            print(f"  OPEN {count}x {text}")
        for text, count in result.notes.items():
            if count:
                print(f"  NOTE at least {count}x {text}")
        # Blocks of ZCT first. They can only come from a building.
        places = sorted(result.places, key=lambda row: (not row[1].startswith("zct"), row))
        for pos, before, after, evidence in places[:SHOWN]:
            print(f"  LOOK {pos}: {before} to {after}, evidence {evidence}")
        if hidden := result.look - len(places[:SHOWN]):
            print(f"  LOOK and {hidden} more without a listed place")
    for problem in problems:
        print("MISSING", problem)
    look, rest = (sum(row) for row in ([result.look for result in found.values()], [sum(result.open.values()) for result in found.values()]))
    code = 1 if look else 2 if rest or problems or not found else 0
    print("TRIAGE:", (f"every one of the {sum(result.total for result in found.values())} changes is a proven tick of the game",
                      f"{look} places may be damage, {rest} are open", f"incomplete, {rest} places are open and {len(problems)} parts are missing")[code])
    print("DIAGNOSIS ONLY. The strict verdict stays as it is, and nothing is waived")
    return code


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("report").add_argument("path", type=Path)
    commands.add_parser("saves").add_argument("path", type=Path)
    args = parser.parse_args(argv)
    if args.command == "report":
        return show(*read_report(args.path.read_text(encoding="utf-8-sig", errors="replace")))
    return show(*read_saves(args.path))


if __name__ == "__main__":
    raise SystemExit(main())
