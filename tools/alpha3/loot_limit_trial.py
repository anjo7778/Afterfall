"""Trial: two fresh LesRaisins items get their stack limit when their loot is rolled, before the first save. Test code only.

LesRaisins 0.4.4 writes minecraft:max_stack_size into these items when a stack is read from disk, so their data changes on the
first reload. The frozen BloodPackReload.java lets the mod do that at once, by writing and reading the stack in memory. This
trial derives a copy for exactly two kinds and only for a container whose loot is rolled by the click that opens it. Loot
tables, saved items and all other items are not touched, and our code sets no limit itself.

prepare                  Write the copies of GunCityCheck.java and BloodPackReload.java.
judge ROOT --exits A B C First the strict rules of gun_restart_check.py, unchanged, then the trial. Read-only, nbtlib 2.0.4.

Exit 0 the strict check passed with the trial active, 1 it did not or the trial did something wrong, 2 incomplete.
Exit 0 is no release and no adoption. The profile without this trial stays failed, run 52459342594.
"""
import argparse
from pathlib import Path

import blood_pack_check
import gun_restart_check
import loot_persist_check

REPO = gun_restart_check.REPO
FROZEN = "src/bloodpack/java/dev/afterfall/BloodPackReload.java"
OUT = "build/alpha3-loot-limit/java/dev/afterfall"
FIELD = "minecraft:max_stack_size"
# Item, the field and value that name its kind, and the limit in the retained report of run 52459342594.
KINDS = (("lrtactical:consumable", "ConsumableId", "lrtactical:blood_pack", 2),
         ("lrtactical:throwable", "ThrowableId", "lrtactical:rgn", 6))
REPLACED = (
    (" * Trial only, compiled only by tools/alpha3-blood-pack.init.gradle.",
     " * Trial only, derived by loot_limit_trial.py for the two kinds below, and only for loot that is rolled right now."),
    ('    private static final String ITEM = "lrtactical:consumable";\n'
     '    private static final String KIND = "lrtactical:blood_pack";\n'
     '    private static volatile int pass;\n',
     '    private static final java.util.Map<String, List<String>> KINDS = java.util.Map.of(\n            '
     + ",\n            ".join(f'"{item}", List.of("{field}", "{kind}")' for item, field, kind, _ in KINDS) + ");\n"
     '    private static final int pass = Integer.getInteger("afterfall.gunPart", 0);\n'
     '    /** The container whose loot the current click rolls. Server thread only. */\n'
     '    private static net.minecraft.core.BlockPos rolling;\n'),
    ('    @SubscribeEvent\n'
     '    public static void starting(ServerAboutToStartEvent event) {\n'
     '        pass++;\n'
     '    }\n',
     '    /** Posted before the block is used, so an unopened container still has its loot table. */\n'
     '    @SubscribeEvent(priority = EventPriority.LOWEST)\n'
     '    public static void clicked(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock event) {\n'
     '        if (event.getLevel().isClientSide()) return;\n'
     '        var block = event.getLevel().getBlockEntity(event.getPos());\n'
     '        rolling = block != null && block.saveWithoutMetadata(event.getLevel().registryAccess()).contains("LootTable")\n'
     '                ? event.getPos().immutable() : null;\n'
     '    }\n'),
    ("            if (!(slot.container instanceof BlockEntity) && !(slot.container instanceof CompoundContainer)) continue;\n",
     "            if (!(slot.container instanceof BlockEntity block) || !block.getBlockPos().equals(rolling)) continue;\n"),
    ("            if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(ITEM)\n",
     "            var kind = KINDS.get(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());\n"
     "            if (stack.isEmpty() || kind == null\n"),
    ("if (names(saved)) reload(", "if (names(saved, kind)) reload("),
    ("    /** LesRaisins keeps the kind in the item's data. Its field name was not verified, so any field may hold it. */\n"
     "    private static boolean names(Tag tag) {\n"
     "        if (tag instanceof CompoundTag data) return data.getAllKeys().stream().anyMatch(key -> names(data.get(key)));\n"
     "        if (tag instanceof ListTag list) return list.stream().anyMatch(BloodPackReload::names);\n"
     "        return tag instanceof StringTag && tag.getAsString().equals(KIND);\n"
     "    }\n",
     "    /** The exact field must hold the exact kind. */\n"
     "    private static boolean names(Tag tag, List<String> kind) {\n"
     "        if (tag instanceof CompoundTag data) return data.getString(kind.get(0)).equals(kind.get(1))\n"
     "                || data.getAllKeys().stream().anyMatch(key -> names(data.get(key), kind));\n"
     "        return tag instanceof ListTag list && list.stream().anyMatch(entry -> names(entry, kind));\n"
     "    }\n"),
)


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fix no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def holds(tag, field, value):
    if isinstance(tag, dict):
        return str(tag.get(field)) == value or any(holds(entry, field, value) for entry in tag.values())
    return isinstance(tag, list) and any(holds(entry, field, value) for entry in tag)


def kind_of(stack):
    """The kind and limit of one of the two items, or None."""
    return next(((kind, limit) for item, field, kind, limit in KINDS
                 if str(stack["id"]) == item and holds(stack.get("components", {}), field, kind)), None)


def check_trial(root):
    failures, review, done = [], [], {}
    # Recorded right after each container was opened for the first time, and before anything was taken.
    opened = loot_persist_check.live(root, "1-opened")[0]
    stacks = {(",".join(map(str, pos)), int(stack["Slot"])): stack
              for pos, entity in opened.items() for stack in entity.get("Items", [])}
    for part in (1, 2, 3):
        path = root / f"logs/part{part}.log"
        for match in blood_pack_check.ROW.finditer(path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""):
            row = match.groupdict()
            place = row["pos"], int(row["slot"])
            name = f"Stack at {place[0]}, slot {place[1]}, process {part}"
            print(f"{name}: {row['result']}, count {row['count']} to {row['now']}, limit {row['limit']}, "
                  f"equal to its reloaded form before {row['before']}, after {row['after']}")
            if part != 1 or row["visit"] != "1":
                failures.append(f"{name}: changed after a restart. The trial must never touch a saved item")
            if row["result"] != "converted":
                failures.append(f"{name}: left unchanged, {row['result']}")
                continue
            if row["count"] != row["now"] or row["after"] != "true" or row["others"] != "true" or place in done:
                failures.append(f"{name}: the count, the result or another slot is wrong")
            if row["before"] != "false":
                review.append(f"{name}: it matched its reloaded form before, so the trial had nothing to solve")
            done[place] = row
    for place, row in done.items():
        stack = stacks.get(place)
        found = stack is not None and kind_of(stack)
        if not found or int(stack.get("count", 1)) != int(row["count"]) or int(row["limit"]) != found[1]:
            failures.append(f"Stack at {place[0]}, slot {place[1]}: the record after opening does not show this item, count and limit")
    for place, stack in stacks.items():
        if found := kind_of(stack):
            limit = stack["components"].get(FIELD)
            print(f"{found[0]} at {place[0]}, slot {place[1]}: {type(limit).__name__} {limit} after its first opening")
            if limit is None or int(limit) != found[1]:
                failures.append(f"{found[0]} at {place[0]}, slot {place[1]}: limit {limit}, expected {found[1]}")
    for _, _, kind, _ in KINDS:
        if not any(place in stacks and (kind_of(stacks[place]) or [None])[0] == kind for place in done):
            review.append(f"No fresh {kind} was converted, so the trial says nothing about it")
    return failures, review


def judge(root, codes):
    failures, review, known = gun_restart_check.judge(root, codes)
    print("STRICT RESULT, unchanged rules:", "FAILED" if failures or known else "INCOMPLETE" if review else "PASSED")
    try:
        found = check_trial(root)
    except (KeyError, OSError, ValueError) as problem:
        found = [f"The trial could not be judged: {problem!r}"], []
    # The known blood pack change must be gone here. If it is still there, the trial failed.
    return failures + known + found[0], review + found[1]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        (REPO / OUT).mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        for change, name in ((gun_restart_check.derive, gun_restart_check.FROZEN), (derive, FROZEN)):
            target = REPO / OUT / Path(name).name
            target.write_text(change((REPO / name).read_text(encoding="utf8")), encoding="utf8")
            print(f"Wrote {target.relative_to(REPO).as_posix()}")
        return 0
    failures, review = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("LOOT LIMIT TRIAL:", ("PASSED, the unchanged strict rules hold with the trial active", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. This is test code and not adopted. Without it the gun profile stays failed, run 52459342594")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
