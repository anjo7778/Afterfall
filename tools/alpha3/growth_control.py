"""The growth check without ZCT Cities: does ordinary Minecraft vary its underground sculk in the same way?

prepare                  Write a copy of the frozen GrowthCheck.java that refuses ZCT instead of requiring it. Seed, chunks,
                         tickets, waiting times and the three processes stay the same.
judge ROOT --exits A B C Compare the stopped saves exactly. The world folders keep their old names, zct-grown and zct-whole.

This is an observation, never a gate. It cannot turn a failed growth check with ZCT into a pass.
Read-only for saves. Requires nbtlib 2.0.4.
Exit 0 sculk varies without ZCT too, 1 a control world is damaged or the run failed, 2 incomplete evidence,
3 sculk is there, but did not vary in this run. That does not show that ZCT is the cause.
"""
import argparse
from collections import Counter
from pathlib import Path

import compare
import fresh_pair_check
import growth_check
import growth_pairs
import save_check

REPO = Path(__file__).resolve().parents[2]
FROZEN = "src/growth/java/dev/afterfall/GrowthCheck.java"
DERIVED = "build/alpha3-growth-control/java/dev/afterfall/GrowthCheck.java"
MARKER = "AF_ZCT_GROWTH control without ZCT Cities"
REPLACED = (
    ('require(ModList.get().isLoaded("zct_cities"), "ZCT Cities is not loaded");',
     'require(!ModList.get().isLoaded("zct_cities"), "ZCT Cities is loaded");\n'
     f'            LogUtils.getLogger().info("{MARKER}");'),
    ('require(enabled.contains("file/no-tacz"), "the no-tacz overlay is not enabled");',
     'require(!enabled.contains("file/no-tacz"), "the no-tacz overlay is enabled");'),
)
SCULK = {"minecraft:sculk_sensor", "minecraft:sculk_shrieker", "minecraft:sculk_catalyst"}  # Those with a block entity.
MAX_PAIRS = 300


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def check_world(world):
    """The control is worth nothing with another seed, with ZCT or with its data pack."""
    import nbtlib

    root = nbtlib.load(world / "level.dat")
    mods = sorted(str(mod["ModId"]) for mod in root["fml"]["LoadingModList"])
    packs = [str(pack) for pack in root["Data"]["DataPacks"]["Enabled"]]
    seed = int(root["Data"]["WorldGenSettings"]["seed"])
    print(f"Control world {world.name}: seed {seed}, mods {mods}, data packs {packs}")
    failures = []
    if seed != compare.SITES[growth_check.ZCT["site"]][0]:
        failures.append(f"{world.name} has another seed: {seed}")
    if any(name.startswith("zct") for name in mods) or any("no-tacz" in pack for pack in packs):
        failures.append(f"{world.name} was not made without ZCT")
    return failures


def block_entities(world):
    """Those in the 25 chunks that the growth check compares, at every height."""
    found, regions = {}, {}
    for x in range(growth_check.CENTER_X - 2, growth_check.CENTER_X + 3):
        for z in range(growth_check.CENTER_Z - 2, growth_check.CENTER_Z + 3):
            chunk = compare.read_chunk(world, x, z, regions)
            found.update((save_check.position(entity), entity) for entity in chunk.get("block_entities", []))
    return found


def list_blocks(found):
    """Print every kind of pair with its number and first place. Nothing is called harmless here."""
    middle = sum(48 <= pos[1] <= 159 for pos, _, _ in found)
    print(f"Different blocks in the 25 chunks: {middle} from Y 48 to 159, {len(found) - middle} at other heights")
    pairs, first = Counter(), {}
    for pos, a, b in found:
        pair = a.split("[")[0], b.split("[")[0]
        pairs[pair] += 1
        first.setdefault(pair, pos)
    for pair, count in pairs.most_common(MAX_PAIRS):
        print(f"PAIR {count}x {pair[0]} to {pair[1]}, first at {first[pair]}")
    return [f"{len(pairs) - MAX_PAIRS} kinds of block pairs did not fit into the list"] if len(pairs) > MAX_PAIRS else []


def compare_worlds(whole, grown):
    """Return the sculk differences, and what is missing for an answer."""
    sides = [block_entities(world) for world in (whole, grown)]
    blocks, review = growth_pairs.differences(whole, grown)
    review += list_blocks(blocks)
    for problem in fresh_pair_check.check_block_entities(*sides):  # The rule that failed with ZCT, unchanged.
        print("DIFFERENT", problem)
    kinds = [{pos: str(entity["id"]) for pos, entity in side.items()} for side in sides]
    sculk = []
    for pos in sorted(kinds[0].keys() | kinds[1].keys()):
        a, b = (side.get(pos) for side in kinds)
        if a != b and pos[1] < 0 and {a, b} - {None} <= SCULK:
            sculk.append(pos)
            chunk = pos[0] // 16, pos[2] // 16
            when = ("first visit, so not caused by the restart" if chunk[0] <= growth_check.BORDER
                    else "generated after the restart in the grown world")
            print(f"SCULK {pos} chunk {chunk}: {a or 'nothing'} in the whole world, {b or 'nothing'} in the grown one, {when}")
    if lost := set(sculk) - {pos for pos, _, _ in blocks}:
        review.append(f"{len(lost)} sculk block entities differ although their blocks are equal, first {min(lost)}")
    amount = [sum(pos[1] < 0 and kind in SCULK for pos, kind in side.items()) for side in kinds]
    print("Underground sculk block entities in the whole and the grown world", amount)
    if not any(amount):
        review.append("No underground sculk here without ZCT, so this place cannot serve as a control")
    return sculk, review


def judge(root, codes):
    logs = []
    for part in (1, 2, 3):
        path = root / "logs" / f"part{part}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
    failures, review = growth_check.check_logs(logs, codes)
    failures += [f"Process {part}: the log does not show the control fixture once"
                 for part, log in enumerate(logs, 1) if log.count(MARKER) != 1]
    worlds = first, grown, whole = root / "copies/1", root / "saves/zct-grown", root / "saves/zct-whole"
    if not all((world / "level.dat").is_file() for world in worlds):
        return failures + ["Not all three saves exist, so nothing was compared"], review, []
    sculk = []
    try:
        for world in worlds:
            failures += check_world(world)
        review += growth_check.check_absent(first)
        chunks = [save_check.full_chunks(world) for world in worlds]
        for label, wanted, found in zip(("first", "grown", "whole"), (growth_check.OLD, growth_check.SITE, growth_check.SITE),
                                        chunks):
            if missing := sorted(wanted - found.keys()):
                failures.append(f"The {label} save lacks {len(missing)} complete site chunks, first {missing[0]}")
        print("--- Old chunks, before and after the new ones were generated")
        failures += save_check.check_level(first, grown) + save_check.check_chunks(*chunks[:2])
        failures += [problem for problem in save_check.check_containers(*chunks[:2])
                     if not problem.startswith("No containers found")]  # An empty landscape is fine here.
        failures += growth_check.check_old(*chunks[:2])
        print("--- Whole world against grown world")
        failures += save_check.check_level(whole, grown)
        review += fresh_pair_check.check_separate(whole, grown)
        sculk, missing = compare_worlds(whole, grown)
        review += missing
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review, sculk


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}, {len(REPLACED)} statements replaced")
        return 0
    failures, review, sculk = judge(args.root, args.exits)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("NO WAIVER: the growth check with ZCT, run 52312536147, stays failed whatever this control shows")
    if failures or review:
        print("CONTROL:", "FAILED" if failures else "INCOMPLETE")
        return 1 if failures else 2
    if sculk:
        print(f"CONTROL: SCULK VARIES WITHOUT ZCT, {len(sculk)} places. ZCT is not needed for this kind of difference. "
              "This does not explain the 12 single places of the run with ZCT")
        return 0
    print("CONTROL: NOT SEEN. Sculk is equal in this one pair of worlds. That neither blames nor clears ZCT")
    return 3


if __name__ == "__main__":
    raise SystemExit(main())
