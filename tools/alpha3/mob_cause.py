"""Did a Minecraft mob make the changes whose cause is open? Reads a kept job log only. No game, no save, and no exit changes.

Run 52541978132 left one open cause: dirt became air at (3173, 87, -1973), by EnderMan$EndermanTakeBlockGoal.tick. In the source of
Minecraft 1.21.1 this code picks up one block of the tag enderman_holdable and leaves air. No submitted rule knew it.

The act is proven only if the recorded history starts at the earlier block, ends at the later one, and exactly this code made the step.
Only soil counts here. Endermen also take flowers, pumpkins, cactus or TNT, but these could belong to a building, so they stay open.
Putting a block down is another act and stays open as well.

Usage: mob_cause.py FILE, the kept log of a job that ran tile_owner.py saves once.
Exit 0 each open cause is now explained, 2 some are left or the report is incomplete. No exit is a waiver or a release.
"""
import argparse
import ast
from collections import Counter
from pathlib import Path
from unittest import mock

from explore_places import name, names
from explore_triage import PREFIX
import structure_trace
import tile_owner

TAKE = "EnderMan$EndermanTakeBlockGoal.tick"
SOIL = names("dirt grass_block podzol coarse_dirt rooted_dirt moss_block mud sand red_sand gravel clay")
RULE = "an enderman took the block"


def step_rule(before, after, cause):
    if cause.split(">")[0] == TAKE:
        return RULE if name(before) in SOIL and name(after) == "minecraft:air" else None
    return tile_owner.step_rule(before, after, cause)


def explain(before, after, history):
    """The proven acts, or None and the reason."""
    chain = [] if history == "none" else [tuple(part.split(" by ", 1)) for part in history.split(" | ")]
    with mock.patch.object(structure_trace, "step_rule", step_rule):
        return structure_trace.cause(before, after, chain)


def judge(text):
    lines = [PREFIX.sub("", line) for line in text.splitlines()]
    sums = [line for line in lines if line.startswith(tile_owner.SUM)]
    problems = [] if len(sums) == 1 else [f"Expected one report of tile_owner.py saves, found {len(sums)}"]
    total = Counter(ast.literal_eval(sums[0][len(tile_owner.SUM):])) if len(sums) == 1 else Counter()
    found = Counter()
    for match in filter(None, map(tile_owner.LINE.match, lines)):
        verdict, x, y, z, before, after, note, history = match.groups()
        if not (note.startswith("cause open") or verdict == "OPEN" and name(after) == "minecraft:bubble_column"):
            continue
        proven, problem = explain(before, after, history)
        found["explained" if proven else "open"] += 1
        print(f"  {'EXPLAINED' if proven else 'OPEN'} ({x}, {y}, {z}), {verdict}: {before} to {after}; {proven or problem}; history {history}")
    if found.total() != total["cause open"]:
        problems.append(f"The report lists {found.total()} open causes, but its sum says {total['cause open']}")
    for problem in problems:
        print("MISSING", problem)
    print(f"MOB CAUSES: {found['explained']} explained, {found['open']} still open. Not judged here: "
          + (", ".join(f"{key} {value}" for key, value in total.items() if key != "cause open") or "nothing"))
    print("The log does not say whether a building stood near these places. DIAGNOSIS ONLY, no waiver. The strict exits stay. RELEASE: BLOCKED")
    return 2 if problems or found["open"] else 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("path", type=Path, help="The kept job log")
    return judge(parser.parse_args(argv).path.read_text(encoding="utf-8-sig", errors="replace"))


if __name__ == "__main__":
    raise SystemExit(main())
