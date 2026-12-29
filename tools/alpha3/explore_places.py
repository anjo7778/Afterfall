"""Judge each changed place of an exploration run by its whole history. A diagnosis only, nothing is waived.

The report of run 52488346315 left 157 changes to look at and 736 open, because it holds no history and not every position.
BlockTrace.java records every state a place went through, with the code that caused it. A change counts as natural only if the
history starts at the block of the earlier copy, ends at the block of the later copy, and EACH step is one that exactly this code
of the game can make, see step_rule. Then every place is one of:
NATURAL     every step proven, and no building material within two blocks. For leaves, whose distance nobody can see, anywhere
BUILDING    every step proven, but building material is that near, or the block itself is some. Possible damage by a known cause
UNRESOLVED  the history is missing, does not fit the copies, or has a step without a rule
Each BUILDING and UNRESOLVED place is printed with its history. None is left out.

prepare                  Write the fixtures of explore_limit_trial.py.
judge ROOT --exits A B C The strict check and the limit trial first, unchanged, then the places. Read-only. Requires nbtlib 2.0.4.

Exit 1 the strict check, the trial or a place that may be damage, else 2 something is incomplete or open, else the strict 0 or 3.
"""
from collections import Counter
from functools import lru_cache
from pathlib import Path
import sys

import entity_life
import explore_change_check
import explore_check
import explore_far_check
import explore_limit_trial
import save_check
from explore_triage import AIR, AREAS, FLUIDS, STEPS, must_look, shape

NEAR = 2


def names(text):
    return {f"minecraft:{name}" for name in text.split()}


FALLING = names("gravel sand red_sand")
WATER_PLANTS = names("seagrass tall_seagrass kelp kelp_plant")
REPLACEABLE = names("short_grass tall_grass fern large_fern dead_bush vine glow_lichen hanging_roots") | names("seagrass tall_seagrass")
PLANTS = REPLACEABLE | WATER_PLANTS | names("moss_carpet dandelion poppy cornflower oxeye_daisy azure_bluet cave_vines cave_vines_plant "
                                            "small_dripleaf spore_blossom brown_mushroom red_mushroom sugar_cane")
# What the land consists of. Everything else counts as building material. Logs do too, because a name cannot tell a tree from a wall.
TERRAIN = AIR | FLUIDS | FALLING | PLANTS | names(
    "stone granite diorite andesite deepslate tuff calcite dripstone_block pointed_dripstone smooth_basalt bedrock dirt grass_block "
    "coarse_dirt rooted_dirt podzol mud clay sandstone red_sandstone moss_block azalea flowering_azalea big_dripleaf big_dripleaf_stem "
    "snow snow_block ice packed_ice blue_ice obsidian magma_block bubble_column amethyst_block budding_amethyst sculk sculk_vein")


def name(state):
    return entity_life.state(state)[0]


def terrain(state):
    block = name(state)
    return block in TERRAIN or block == "no section" or block.startswith("minecraft:") and block.endswith(("_leaves", "_ore"))


def step_rule(before, after, cause):
    """The name of the game's own act that turns before into after by this code, or None. Read in the Minecraft 1.21.1 source."""
    code, a, b, kind = cause.split(">")[0], name(before), name(after), shape(before, after)
    source = "level=0" in entity_life.state(before)[1]
    if code == "LeavesBlock.tick":
        return "leaf distance" if kind == "leaves" else None
    if code in ("FlowingFluid.tick", "FlowingFluid.spreadTo") and kind == "fluid":
        return "flowing"
    if code == "FlowingFluid.spreadTo":
        return "plant washed away" if a in PLANTS and b in FLUIDS else None
    if code == "FallingBlockEntity.fall":
        return "block fell" if a in FALLING and b == "minecraft:air" else None
    if code == "FallingBlockEntity.tick":
        return "block landed" if a in AIR | FLUIDS | REPLACEABLE and b in FALLING else None
    if code == "Block.updateOrDestroy":  # A plant without support. What lives in water leaves water.
        gone = b == "minecraft:water" and "level=0" in entity_life.state(after)[1] if a in WATER_PLANTS else b == "minecraft:air"
        return "plant lost its support" if a in PLANTS and gone else None
    if code in ("LiquidBlock.onPlace", "LiquidBlock.neighborChanged"):
        if a == "minecraft:lava" and b == ("minecraft:obsidian" if source else "minecraft:cobblestone"):
            return "lava met water"
        # Lava that hardens in the moment it arrives is never announced itself.
        return "lava met water" if code == "LiquidBlock.onPlace" and a in AIR | PLANTS and b == "minecraft:cobblestone" else None
    if code == "LavaFluid.spreadTo":
        return "lava met water" if a == "minecraft:water" and b == "minecraft:stone" else None
    if code == "LevelChunk.postProcessGeneration":
        return "chunk finished" if a == b and kind != "suspect" or a in PLANTS and b == "minecraft:air" else None
    if code.startswith("silent after "):
        return "adapted to a neighbour" if a == b and a not in FLUIDS else None
    return None


def follow(before, after, chain):
    """Return the rules of all steps, or None and the reason."""
    rules, now = [], before
    for state, cause in chain:
        if entity_life.state(state) == entity_life.state(now):
            continue  # An announcement without a change.
        if not (rule := step_rule(now, state, cause)):
            return None, f"no rule for {now} to {state}"
        rules.append(rule)
        now = state
    if entity_life.state(now) != entity_life.state(after):
        return None, "nothing recorded" if not chain else f"the history ends at {now}"
    return rules, ""


def judge_place(pos, before, after, chain, look):
    """Return the verdict and why. look gives the block of the earlier copy at any place."""
    rules, problem = follow(before, after, chain)
    if rules is None:
        return "UNRESOLVED", problem
    if set(rules) == {"leaf distance"}:
        return "NATURAL", "leaf distance"
    x, y, z = pos
    reach = range(-NEAR, NEAR + 1)
    near = {name(state) for dx in reach for dy in reach for dz in reach
            if not terrain(state := look((x + dx, y + dy, z + dz)))} | {name(state) for state in (before,) if not terrain(state)}
    why = ", ".join(dict.fromkeys(rules))
    return ("BUILDING", f"{why}. Near: {', '.join(sorted(near)[:6])}") if near else ("NATURAL", why)


def read_trace(root, part):
    """Map each place to its states and causes in order. Also return what is wrong with the record."""
    path = root / f"live/trace-part{part}.tsv"
    if not path.is_file():
        return {}, "missing"
    first, *rows = [line.split("\t") for line in path.read_text(encoding="utf8").splitlines()]
    chains = {}
    for x, y, z, _, state, cause in rows:
        chains.setdefault((int(x), int(y), int(z)), []).append((state, cause))
    return chains, None if first == ["closed", str(part), str(len(rows)), "false"] else f"incomplete: {first}, {len(rows)} steps"


def finder(chunks):
    @lru_cache(maxsize=None)
    def sections(key):
        return save_check.decode(save_check.parse(chunks[key])) if key in chunks else {}

    def look(pos):
        x, y, z = pos
        section = sections((x // 16, z // 16)).get(y // 16)
        return section(y % 16 * 256 + z % 16 * 16 + x % 16) if section else "no section"
    return look


def changed(old, new, keys):
    for key in sorted(keys & old.keys() & new.keys()):
        if old[key] == new[key]:
            continue
        chunk = save_check.parse(old[key])
        left, right = save_check.decode(chunk), save_check.decode(save_check.parse(new[key]))
        waiting = None
        for y in sorted(left.keys() | right.keys()):
            a, b = (side.get(y, lambda i: "no section") for side in (left, right))
            for i in range(4096):
                before, after = a(i), b(i)
                if before != after:
                    waiting = waiting or explore_change_check.waiting(chunk)
                    pos = 16 * key[0] + i % 16, 16 * y + i // 256, 16 * key[1] + i // 16 % 16
                    yield pos, before, after, [word for word, places in zip(("a tick was waiting", "marked for finishing"), waiting) if pos in places]


def beside(pos, chains):
    """The last causes recorded at the six neighbours, as a hint for a place without its own history."""
    x, y, z = pos
    return sorted({chains[near][-1][1].split(">")[0] for near in ((x - 1, y, z), (x + 1, y, z), (x, y - 1, z), (x, y + 1, z), (x, y, z - 1), (x, y, z + 1))
                   if near in chains})


def report(old, new, keys, chains):
    """Print the natural changes by rule and every other place. Return the verdicts, and how many places may be damage."""
    look, totals, natural, pairs, rows, bad = finder(old), Counter(), Counter(), Counter(), [], 0
    for pos, before, after, waits in changed(old, new, keys):
        verdict, why = judge_place(pos, before, after, chains.get(pos, []), look)
        totals[verdict] += 1
        if verdict == "NATURAL":
            natural[why] += 1
            continue
        pairs[verdict, why.partition(". Near")[0] if verdict == "BUILDING" else f"{name(before)} to {name(after)}"] += 1
        bad += verdict == "BUILDING" or must_look(before, after)
        rows.append((verdict, not must_look(before, after), pos, before, after, why, waits))
    print("  " + "  ".join(f"{verdict} {totals[verdict]}" for verdict in ("NATURAL", "BUILDING", "UNRESOLVED")))
    for why, count in natural.most_common():
        print(f"  NATURAL {count}x {why}")
    for (verdict, text), count in pairs.most_common():
        print(f"  {verdict} {count}x {text}")
    for verdict, _, pos, before, after, why, waits in sorted(rows, key=lambda row: row[:3]):
        history = " | ".join(f"{state} by {cause}" for state, cause in chains.get(pos, [])) or "none"
        hints = "".join(f"; {word}" for word in waits)
        if history == "none" and (causes := beside(pos, chains)):
            hints += "; next to it: " + ", ".join(causes)
        print(f"  {verdict} {pos}: {before} to {after}; {why}{hints}; history {history}")
    return totals, bad


def judge(root):
    totals, bad, missing = Counter(), 0, []
    site = explore_check.area(0)
    land = set().union(*map(explore_check.area, {east for trip in explore_far_check.TRIPS.values() for east in trip})) - site
    for step in STEPS:
        copies = [root / "copies" / str(number) for number in step]
        if not all((copy / "level.dat").is_file() for copy in copies):
            missing.append(f"Copy {step[0]} to {step[1]}: one of them does not exist")
            continue
        old, new = map(save_check.full_chunks, copies)
        chains, problem = read_trace(root, step[1])
        if problem:
            missing.append(f"Copy {step[0]} to {step[1]}: the history is {problem}")
        for area, keys in zip(AREAS, (site, land)):
            print(f"--- Places, copy {step[0]} to {step[1]}, {area}")
            found, count = report(old, new, keys, chains)
            totals += found
            bad += count
    for problem in missing:
        print("MISSING", problem)
    print(f"PLACES: {totals.total()} changed, {totals['NATURAL']} natural, {totals['BUILDING']} at building material, "
          f"{totals['UNRESOLVED']} unresolved. {bad} may be damage")
    return 1 if bad else 2 if missing or totals["UNRESOLVED"] else 0


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    strict = explore_limit_trial.main(argv)
    if argv[0] == "prepare":
        return strict
    print("=== PLACES. The verdicts above stay as they are")
    try:
        code = judge(Path(argv[1]))
    except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
        print(f"MISSING The places could not be judged: {problem!r}")
        code = 2
    print("DIAGNOSIS ONLY. A natural cause is not a waiver. RELEASE: BLOCKED")
    return next((value for value in (1, 2) if value in (strict, code)), strict)


if __name__ == "__main__":
    raise SystemExit(main())
