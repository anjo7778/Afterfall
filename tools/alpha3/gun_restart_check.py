"""Real gun loot across two full game restarts on NeoForge 21.1.262 with ZCT Cities, TaCZ and LesRaisins. No vehicle mods.

The visits are those of the frozen GunCityCheck.java at the vehicle base, seed 7211, but each runs in its own game process.
Containers, items, inventory and rooms are judged by loot_persist_check.py and gun_city_check.py with their rules unchanged.

prepare                  Write the changed copy of GunCityCheck.java.
judge ROOT --exits A B C Read-only. Requires nbtlib 2.0.4.

Exit 0 passed, 1 failure, 2 incomplete, 3 the strict rules failed only on the known blood pack change. 3 is not a pass,
because the owner has not decided on that change. No exit is a release.
"""
import argparse
from collections import Counter
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from unittest import mock

import gun_city_check
import loot_persist_check
import same_save_guns
import save_check
from reopen_check import PASSES, SCOPES, check_log
from state_check import check_random_ticks

REPO = Path(__file__).resolve().parents[2]
FROZEN = "src/guncity/java/dev/afterfall/GunCityCheck.java"
DERIVED = "build/alpha3-gun-restart/java/dev/afterfall/GunCityCheck.java"
# The rooms of the base. They kept these containers without vehicles too. How many vehicle and military ones exist is only printed.
SITE = {"medical": 7, "industrial": 8}
BOXES = SCOPES["full"]["boxes"]
PACK, KIND, FIELD, LIMIT = "lrtactical:consumable", "lrtactical:blood_pack", "minecraft:max_stack_size", 2
REPLACED = (
    ("int pass = 1;", 'int pass = Integer.getInteger("afterfall.gunPart", 0);'),
    ('List.of("zct_cities", "create", "railways", "createbigcannons", "simulated", "sable",\n'
     '                    "tacz", "lrtactical")', 'List.of("zct_cities", "tacz", "lrtactical")'),
    ('List.of("zct_lights", "pointblank")', 'List.of("create", "sable", "zct_lights", "pointblank")'),
    ("start scope=full", "start scope=zct"),
    ('            require(!Files.exists(save(client).resolve("level.dat")), "world already exists");\n',
     '            require(pass >= 1 && pass <= PASSES && Files.exists(save(client).resolve("level.dat")) == (pass > 1),\n'
     '                    "wrong world for part " + pass);\n'
     '            if (pass > 1) {\n'
     '                began = System.nanoTime();\n'
     '                stage = Stage.REOPEN;\n'
     '                return;\n'
     '            }\n'),
    ('            if (pass == PASSES) {\n'
     '                stage = Stage.DONE;\n'
     '                LogUtils.getLogger().info("AF_ZCT_SAVE DONE passes={}", PASSES);\n'
     '                client.stop();\n'
     '            } else {\n'
     '                pass++;\n'
     '                began = System.nanoTime();\n'
     '                stage = Stage.REOPEN;\n'
     '            }\n',
     '            stage = Stage.DONE;\n'
     '            LogUtils.getLogger().info("AF_ZCT_SAVE DONE pass={}", pass);\n'
     '            client.stop();\n'),
    ("if (pass == 1) choose(level);", "if (pass == 1) choose(level); else restore(level);"),
    ("    /** One step per tick: stand at the container,",
     '    /** A new process knows the containers only from the record of the first one. */\n'
     '    private static void restore(ServerLevel level) {\n'
     '        ALL.addAll(recorded(level, "1-fresh"));\n'
     '        TARGETS.addAll(recorded(level, "1-opened"));\n'
     '        require(!TARGETS.isEmpty(), "no record of the first visit");\n'
     '    }\n\n'
     '    private static List<BlockPos> recorded(ServerLevel level, String moment) {\n'
     '        try (var files = Files.list(level.getServer().getServerDirectory().resolve("live").resolve(moment))) {\n'
     '            return files.map(file -> file.getFileName().toString()).filter(name -> !name.equals("player.nbt"))\n'
     '                    .map(name -> name.replace(".nbt", "").split("_"))\n'
     '                    .map(at -> new BlockPos(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2])))\n'
     '                    .sorted().toList();\n'
     '        } catch (IOException problem) {\n'
     '            throw new UncheckedIOException(problem);\n'
     '        }\n'
     '    }\n\n'
     '    /** One step per tick: stand at the container,'),
)
OPEN = (
    "the LesRaisins blood pack, which changes on its first reload. Owner decision",
    "firing, dropping or storing a gun. It is only carried",
    "new land and unloading with opened loot, vehicle mods, a crash or a backup of a running world",
    "the private Alpha and every other source tree, and seams, which a person must look at",
)


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def strip(tag, seen):
    """Remove the stack limit from blood packs, and only from them. Its old value goes to seen, None if it was absent."""
    if isinstance(tag, dict):
        parts = tag.get("components")
        if str(tag.get("id")) == PACK and isinstance(parts, dict) and KIND in str(parts):
            value = parts.pop(FIELD, None)
            seen.append(None if value is None else int(value))
        for value in tag.values():
            strip(value, seen)
    elif isinstance(tag, list):
        for value in tag:
            strip(value, seen)
    return tag


def pack_limits(root):
    """The stored stack limits of all blood packs in opened containers and the inventory, by visit."""
    places, found = loot_persist_check.live(root, "1-opened")[0].keys(), {}
    for number in range(1, PASSES + 1):
        records = [loot_persist_check.live(root, f"{number}-{moment}")
                   for moment in (("opened", "left") if number == 1 else ("loaded", "opened", "left"))]
        records.append(loot_persist_check.disk(root / "copies" / str(number), places))
        found[number] = []
        for containers, bag in records:
            strip([*containers.values(), bag if bag is not None else []], found[number])
    return found


def only_blood_packs(root, kinds):
    """True if the first reload wrote the limit of 2 into every blood pack, it stayed, and nothing else differs."""
    limits = pack_limits(root)
    print("Stored blood pack limits by visit", {number: dict(Counter(map(str, seen))) for number, seen in limits.items()})
    if any(set(seen) != {None if number == 1 else LIMIT} for number, seen in limits.items()):
        return False
    parse, live, disk = save_check.parse, loot_persist_check.live, loot_persist_check.disk

    def parsed(raw):
        chunk = parse(raw)
        strip(chunk.get("block_entities", []), [])
        return chunk

    def without(read):
        def changed(*args):
            containers, bag = read(*args)
            strip([*containers.values(), bag if bag is not None else []], [])
            return containers, bag
        return changed

    # The same strict rules once more, on data that lacks only this field.
    with (redirect_stdout(StringIO()), mock.patch.object(save_check, "parse", parsed),
          mock.patch.multiple(loot_persist_check, live=without(live), disk=without(disk))):
        return not loot_persist_check.check(root, kinds, BOXES)[0]


def judge(root, codes):
    """Return failures, missing evidence, and strict failures that the known blood pack change fully explains."""
    failures, review, known, logs = [], [], [], []

    def add(result, label=""):
        for target, problems in zip((failures, review), result):
            target.extend(label + problem for problem in problems)

    for number, code in enumerate(codes, 1):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
        add(check_log(logs[-1], code, "zct", [number], f"DONE pass={number}"), f"Process {number}: ")
    add(gun_city_check.check_tables("\n".join(logs)))
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    copies = [root / "copies" / str(number) for number in range(1, PASSES + 1)]
    if not all((copy / "level.dat").is_file() for copy in copies):
        failures.append("Not all three saves exist, so none were compared")
        return failures, review, known
    try:
        for copy in copies:
            failures += same_save_guns.check_profile(copy)
        add(check_random_ticks(root))
        add(gun_city_check.check_guns(root))
        gun_city_check.show_changes(root)
        fresh = loot_persist_check.live(root, "1-fresh")[0]
        kinds = {**Counter(save_check.loot(entity)[0].rsplit("/", 1)[-1] for entity in fresh.values()), **SITE}
        strict, missing = loot_persist_check.check(root, kinds, BOXES)
        review += missing
        if strict and only_blood_packs(root, kinds):
            known += strict
        else:
            failures += strict
    except (KeyError, OSError, TypeError, ValueError) as problem:
        failures.append(f"The data could not be compared: {problem!r}")
    return failures, review, known


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review, known = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("STRICT FAIL, known blood pack change", known), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 3 if known else 0
    print("GUN LOOT ACROSS RESTARTS:", {
        0: "PASSED, one world, three game processes", 1: "FAILED", 2: "INCOMPLETE",
        3: "NOT PASSED. The strict rules failed only because the first reload wrote a stack limit into blood packs"}[code])
    print("RELEASE: BLOCKED. Not covered by this check:")
    for row in OPEN:
        print("  -", row)
    return code


if __name__ == "__main__":
    raise SystemExit(main())
