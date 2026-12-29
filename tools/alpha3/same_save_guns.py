"""The accepted same-save check on NeoForge 21.1.262 with ZCT Cities, TaCZ and LesRaisins. No vehicle mods, no data pack.

Site, steps and rules are those of same_save_check.py, unchanged. This file changes two conditions of its fixture, and adds:
every copy of the save must name the loader and mods of this profile, no file data pack may be enabled, and no loot table may
lead to a missing one.

prepare                  Write the fixture.
judge ROOT --exits A B C Exit 0 passed, 1 damage, a failed run or another profile, 2 incomplete. Exit 0 is no release.

Read-only. Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path

import growth_control
import gun_city_check
import same_save_check

REPO = same_save_check.REPO
DERIVED = "build/alpha3-same-save-guns/java/dev/afterfall/GrowthCheck.java"
NEOFORGE = "21.1.262"
NEEDED = "zct_cities", "tacz", "lrtactical", "afterfall"
ABSENT = "create", "sable", "zct_lights", "pointblank"
REPLACED = (
    ('require(!ModList.get().isLoaded("create") && !ModList.get().isLoaded("tacz"), "expected ZCT Cities alone");',
     'require(!ModList.get().isLoaded("create") && ModList.get().isLoaded("tacz") && ModList.get().isLoaded("lrtactical"),\n'
     '                    "expected ZCT Cities, TaCZ and LesRaisins");'),
    ('require(enabled.contains("file/no-tacz"), "the no-tacz overlay is not enabled");',
     'require(enabled.stream().noneMatch(id -> id.startsWith("file/")), "unexpected data packs " + enabled);'),
)
OPEN = ("guns in use, dropped or carried. Only unopened containers are compared here", *same_save_check.OPEN)


def derive(source):
    source = same_save_check.derive(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The same-save fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def check_profile(world):
    """The game writes its loader, mods and enabled packs into every level.dat."""
    import nbtlib

    root = nbtlib.load(world / "level.dat")
    mods = {str(mod["ModId"]): str(mod["ModVersion"]) for mod in root.get("fml", {}).get("LoadingModList", [])}
    packs = [str(pack) for pack in root["Data"].get("DataPacks", {}).get("Enabled", [])]
    print(f"{world.name}: NeoForge {mods.get('neoforge')}", {name: mods.get(name) for name in NEEDED}, "packs", packs)
    problems = []
    if mods.get("neoforge") != NEOFORGE:
        problems.append(f"made with NeoForge {mods.get('neoforge')}, expected {NEOFORGE}")
    if missing := [name for name in NEEDED if name not in mods]:
        problems.append(f"made without {missing}")
    if extra := [name for name in ABSENT if name in mods]:
        problems.append(f"made with {extra}, which are not part of this profile")
    if files := [pack for pack in packs if pack.startswith("file/")]:
        problems.append(f"has the data packs {files}")
    return [f"Save {world.name}: {problem}" for problem in problems]


def judge(root, codes):
    failures, review = same_save_check.judge(root, codes)
    for world in (root / "copies/1", root / "copies/2", root / "saves" / same_save_check.WORLD):
        if (world / "level.dat").is_file():  # A missing save has failed above.
            failures += check_profile(world)
    logs = [path.read_text(encoding="utf8", errors="replace") for path in sorted((root / "logs").glob("part*.log"))]
    for target, problems in zip((failures, review), gun_city_check.check_tables("\n".join(logs))):
        target.extend(problems)
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / growth_control.FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review = judge(args.root, args.exits)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("SAME SAVE WITH GUN MODS:", "FAILED" if failures else "INCOMPLETE" if review else
          f"PASSED for new land, unloading and restarts at Calvale, one world, NeoForge {NEOFORGE}")
    print("RELEASE: BLOCKED. Not covered by this check:")
    for row in OPEN:
        print("  -", row)
    return 1 if failures else 2 if review else 0


if __name__ == "__main__":
    raise SystemExit(main())
