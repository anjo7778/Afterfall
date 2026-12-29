"""Tell the order of generation from the restart. The growth check with a fourth process that expands in stages, without a restart.

prepare                 Write a copy of the frozen GrowthCheck.java with a part 4 and an optional fixed order of chunks.
judge ROOT --exits A B C D --mode MODE --list NEW_TEXT_FILE
                        Compare three new worlds: whole (all at once), staged (west, pause, rest, one process) and grown (west,
                        pause, restart, rest). Staged and grown use the same seed, tickets, order and waiting times.

Modes: batch   all tickets at once, as in the growth check. Shows what the staged order does without any restart.
       serial  one ticket at a time in the same order. The next chunk is only requested when the last one is complete, so the
               order no longer depends on threads, stages or restarts. A trial of a mitigation, with features unchanged.

Every differing block at every height in the 25 chunks goes to the list file. A diagnosis, never a gate and no waiver.
Exit 0 batch: grown equals staged, so this run needs no restart to explain it. serial: all three worlds are equal
     1 damage or a failed run, 2 incomplete or unmatched evidence, 3 differences remain. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
import hashlib
from pathlib import Path
import re

import fresh_pair_check
import growth_check
from growth_control import block_entities
import growth_pairs
import growth_repeat
import reopen_check
from restart_check import PROCESS
import save_check

REPO = Path(__file__).resolve().parents[2]
FROZEN = "src/growth/java/dev/afterfall/GrowthCheck.java"
DERIVED = "build/alpha3-growth-order/java/dev/afterfall/GrowthCheck.java"
SAME, OPEN = growth_repeat.SAME, growth_repeat.OPEN  # Grown equals staged, or only grown differs.
STAGED, ALL = "ONLY THE STAGED WORLD DIFFERS", "ALL THREE WORLDS DIFFER"
COLUMNS = ("x", "y", "z", "reason", "whole", "staged_no_restart", "grown_with_restart", "before_restart", "chunk_before_restart")
BOUNDARY = re.compile(r"AF_ZCT_GROWTH boundary part=4 statuses=(\S.*)")
MAX_PROBLEMS = 200
REPLACED = (
    ("import net.minecraft.server.level.TicketType;\n",
     "import net.minecraft.server.level.ServerChunkCache;\nimport net.minecraft.server.level.TicketType;\n"),
    ("import net.minecraft.world.level.WorldDataConfiguration;\n",
     "import net.minecraft.world.level.WorldDataConfiguration;\nimport net.minecraft.world.level.chunk.status.ChunkStatus;\n"),
    ('PART == 3 ? "zct-whole" : "zct-grown";', 'PART == 3 ? "zct-whole" : PART == 4 ? "zct-staged" : "zct-grown";'),
    ("    private static int heldFrom;\n",
     "    private static int heldFrom;\n"
     '    private static final boolean SERIAL = Boolean.getBoolean("afterfall.growthSerial");\n'
     "    private static int issued;\n"
     "    private static boolean expanded;\n"),
    ('require(PART >= 1 && PART <= 3, "unknown part " + PART);',
     'require(PART >= 1 && PART <= 4, "unknown part " + PART);\n'
     '            LogUtils.getLogger().info("AF_ZCT_GROWTH order part={} serial={}", PART, SERIAL);'),
    ("for (var pos : wanted()) chunks.addRegionTicket(TICKET, pos, 0, pos); // Complete, but never ticking.",
     "request(chunks);"),
    ("if (server.getTickCount() % 10 != 0) return;", "if (!request(chunks) || server.getTickCount() % 10 != 0) return;"),
    ("} else if (stage == Stage.HOLDING && server.getTickCount() - heldFrom >= HOLD_TICKS) {\n",
     "} else if (stage == Stage.HOLDING && server.getTickCount() - heldFrom >= HOLD_TICKS) {\n"
     "            if (PART == 4 && !expanded) { // Where part 1 leaves the game. The tickets stay, so nothing is unloaded.\n"
     "                recordBoundary(chunks);\n"
     "                expanded = true;\n"
     "                issued = 0;\n"
     "                stage = Stage.GENERATING;\n"
     "                request(chunks);\n"
     "                return;\n"
     "            }\n"),
    ("(PART == 1 ? BORDER : CENTER.x + RADIUS)", "(PART == 1 || PART == 4 && !expanded ? BORDER : CENTER.x + RADIUS)"),
    ("    private static String screenName(Minecraft client) {\n",
     "    /** Complete, but never ticking. All tickets at once, or the next one only when the last chunk is complete. */\n"
     "    private static boolean request(ServerChunkCache chunks) {\n"
     "        var wanted = wanted();\n"
     "        if (SERIAL && issued > 0) {\n"
     "            var last = wanted.get(issued - 1);\n"
     "            if (chunks.getChunkNow(last.x, last.z) == null) return false;\n"
     "        }\n"
     "        int until = SERIAL ? Math.min(issued + 1, wanted.size()) : wanted.size();\n"
     "        while (issued < until) {\n"
     "            var pos = wanted.get(issued++);\n"
     "            chunks.addRegionTicket(TICKET, pos, 0, pos);\n"
     "        }\n"
     "        return issued == wanted.size();\n"
     "    }\n\n"
     "    /** Requests nothing. The complete west has already brought every chunk of the site into memory. */\n"
     "    private static void recordBoundary(ServerChunkCache chunks) {\n"
     "        var found = new StringBuilder();\n"
     "        for (int x = CENTER.x - RADIUS; x <= CENTER.x + RADIUS; x++) {\n"
     "            for (int z = CENTER.z - RADIUS; z <= CENTER.z + RADIUS; z++) {\n"
     "                var chunk = chunks.getChunk(x, z, ChunkStatus.EMPTY, false);\n"
     "                found.append(' ').append(x).append(',').append(z).append('=')\n"
     '                        .append(chunk == null ? "missing" : chunk.getPersistedStatus());\n'
     "            }\n"
     "        }\n"
     '        LogUtils.getLogger().info("AF_ZCT_GROWTH boundary part={} statuses={}", PART, found.substring(1));\n'
     "    }\n\n"
     "    private static String screenName(Minecraft client) {\n"),
)


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def check_logs(logs, code, mode):
    """Part 4, and the mode of all parts. Parts 1 to 3 are judged by the unchanged growth check."""
    result = reopen_check.check_log(logs[3], code, "zct", (), "DONE part=4")
    failures, review = ([f"Process 4: {problem}" for problem in problems] for problems in result)
    for part, log in enumerate(logs, 1):
        if log.count(f"AF_ZCT_GROWTH order part={part} serial={'true' if mode == 'serial' else 'false'}") != 1:
            failures.append(f"Process {part}: the log does not show mode {mode} once")
    for size in (len(growth_check.OLD), len(growth_check.SITE)):
        if logs[3].count(f"AF_ZCT_GROWTH ready part=4 chunks={size}") != 1:
            failures.append(f"Process 4: the stage with {size} chunks was not completed once")
    starts = [[int(start) for _, _, start in PROCESS.findall(log)] for log in logs[2:]]
    if [len(found) for found in starts] != [1, 1] or not starts[0] < starts[1]:
        failures.append("The logs do not show process 4 as a later process")
    return failures, review


def check_boundary(log, before):
    """Both stages must begin from the same chunk statuses, or the staged world is no matched control."""
    rows = BOUNDARY.findall(log)
    if len(rows) != 1:
        return ["Process 4 did not record the chunk statuses at the boundary once"]
    memory = {}
    for row in rows[0].split():
        pos, status = row.split("=")
        x, z = pos.split(",")
        memory[int(x), int(z)] = status
    saved = dict.fromkeys(growth_check.SITE, "missing")
    saved.update((key, str(save_check.parse(raw)["Status"]))
                 for key, raw in save_check.records(before / "region") if key in saved)
    print("Chunk statuses at the boundary, saved before the restart", dict(sorted(Counter(saved.values()).items())),
          " staged", dict(sorted(Counter(memory.values()).items())))
    wrong = sorted(key for key in saved.keys() | memory.keys() if saved.get(key) != memory.get(key))
    return [f"{len(wrong)} chunks had another status at the boundary, first {wrong[0]}: saved {saved.get(wrong[0])}, "
            f"staged {memory.get(wrong[0])}"] if wrong else []


def compare_blocks(before, whole, staged, grown):
    """Return every place where one of the three worlds differs, as reason, three blocks, and block and status before the restart."""
    sides, review = [], []
    for world in (staged, grown):
        found, missing = growth_pairs.differences(whole, world)
        sides.append({pos: (a, b) for pos, a, b in found})
        review += missing
    rows = {}
    for pos, (status, early) in growth_repeat.early_blocks(before, sides[0].keys() | sides[1].keys()).items():
        first = next(side[pos][0] for side in sides if pos in side)
        second, third = (side[pos][1] if pos in side else first for side in sides)
        reason = SAME if second == third else OPEN if second == first else STAGED if third == first else ALL
        rows[pos] = reason, first, second, third, early, status
    return rows, review


def write_list(path, rows):
    lines = ["\t".join(COLUMNS), *("\t".join((*map(str, pos), *row)) for pos, row in sorted(rows.items()))]
    data = ("\n".join(lines) + "\n").encode("utf8")
    path.write_bytes(data)
    if path.read_bytes() != data:
        raise ValueError(f"The complete list {path.name} was not written whole")
    print(f"COMPLETE LIST {path.name}: {len(rows)} places, SHA-256 {hashlib.sha256(data).hexdigest()}")


def compare_entities(first, second, label):
    """Block entities with sculk in the 25 chunks, and unopened containers of the whole site."""
    problems = fresh_pair_check.check_block_entities(block_entities(first), block_entities(second))
    chunks = [{key: raw for key, raw in save_check.full_chunks(world).items() if key in growth_check.SITE}
              for world in (first, second)]
    for found in fresh_pair_check.check_containers(*chunks, set()):
        problems += found
    print(f"{label}: {len(problems)} block entities or containers differ")
    for problem in problems[:MAX_PROBLEMS]:
        print(f"ENTITY {label}: {problem}")
    if len(problems) > MAX_PROBLEMS:
        print(f"{len(problems) - MAX_PROBLEMS} more are not printed")
    return problems


def summarize(rows):
    """The west was complete before the restart, so a difference there between staged and grown is ordinary variation."""
    for name, west in (("west, complete at the boundary", True), ("east, completed after it", False)):
        count = Counter(row[0] for pos, row in rows.items() if (pos[0] // 16 <= growth_check.BORDER) == west)
        print(f"SIDE {name}: whole and grown differ at {count[SAME] + count[OPEN] + count[ALL]} places, staged has the block of "
              f"grown at {count[SAME]} of them. Staged and grown differ at {count[OPEN] + count[STAGED] + count[ALL]}")


def judge(root, codes, mode, target):
    """Return failures, what is missing, and how many differences remain for this mode."""
    logs = [growth_repeat.read(root / f"logs/part{part}.log") for part in (1, 2, 3, 4)]
    failures, review = check_logs(logs, codes[3], mode)
    failures += [f"Process {part} exited with {code}" for part, code in enumerate(codes[:3], 1) if code]
    before, grown, whole, staged = worlds = [
        root / name for name in ("copies/1", "saves/zct-grown", "saves/zct-whole", "saves/zct-staged")]
    if not all((world / "level.dat").is_file() for world in worlds):
        return [*failures, "Not all four saves exist, so nothing was compared"], review, 0
    remain = 0
    try:
        failures += save_check.check_level(grown, staged)
        review += fresh_pair_check.check_separate(whole, staged) + fresh_pair_check.check_separate(grown, staged)
        review += check_boundary(logs[3], before)
        for name, world in (("grown", grown), ("whole", whole), ("staged", staged)):
            if missing := sorted(growth_check.SITE - save_check.full_chunks(world).keys()):
                failures.append(f"The {name} world lacks {len(missing)} complete site chunks, first {missing[0]}")
        failures += growth_check.check_old(save_check.full_chunks(before), save_check.full_chunks(grown))
        rows, missing = compare_blocks(before, whole, staged, grown)
        review += missing
        write_list(target, rows)
        summarize(rows)
        print("In the list below first is the whole world, second the staged one without a restart, grown the one with a restart")
        growth_repeat.print_rows(rows)
        problems = compare_entities(staged, grown, "staged against grown")
        others = compare_entities(whole, staged, "whole against staged")
        if mode == "serial":
            remain = len(rows) + len(problems) + len(others)
        else:
            remain = sum(row[0] != SAME for row in rows.values()) + len(problems)
            if not rows and not problems and not others:
                review.append("All three worlds are equal this time, so there is no divergence to explain")
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review, remain


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
    command.add_argument("--exits", type=int, nargs=4, required=True, metavar=("FIRST", "SECOND", "THIRD", "FOURTH"))
    command.add_argument("--mode", choices=("batch", "serial"), required=True)
    command.add_argument("--list", type=Path, required=True, help="Text file for every differing place")
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}, {len(REPLACED)} statements replaced")
        return 0
    failures, review, remain = judge(args.root, args.exits, args.mode, args.list)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures or review:
        verdict = "FAILED" if failures else "INCOMPLETE"
    elif args.mode == "serial":
        verdict = (f"{remain} differences remain with a fixed order" if remain else
                   "NO DIVERGENCE. With a fixed order all three worlds are equal, with and without a restart")
    else:
        verdict = (f"{remain} differences between staged and grown. Compare them with the west, where no restart was involved"
                   if remain else "THE STAGED ORDER IS ENOUGH. Without a restart the world is the same as with one")
    print(f"ORDER DIAGNOSIS, mode {args.mode}: {verdict}")
    print("The strict verdict is not changed by this, and there is no waiver for sculk")
    return 1 if failures else 2 if review else 3 if remain else 0


if __name__ == "__main__":
    raise SystemExit(main())
