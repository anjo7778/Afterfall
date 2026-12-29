"""Find where a world first diverges after a restart, and whether one more finished column removes that or only moves it.

prepare                    Write the serial fixture of growth_order.py with a chosen border and a trace.
strict ROOT --border X --exits A B C
                           The frozen growth_check.py with the border that this run used. No rule changes.
judge ROOT --border X --exits A B C D --list NEW_TEXT_FILE --core NEW_TEXT_FILE
                           All checks of growth_order.py in serial mode for the inner 25 chunks, then all 81 chunks of the site
                           at every height, then the trace.

Border 200 repeats the conditions of run 52441318823. Border 201 finishes one more column before the pause.
The trace has the state of the chunks around each ticket, right after that ticket is complete, in all four processes. It also
covers unfinished chunks up to two outside the site, which no save comparison can judge.
Status, blocks, biomes and structure references count as differences. Height maps and the order of the references are hidden
state. They are printed as a possible cause, but only their effect counts.

A diagnosis, never a gate and no waiver. Exit 0 everything is equal, 1 damage or a failed run, 2 incomplete evidence,
3 differences remain, inside or outside the inner 25 chunks. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from contextlib import contextmanager
from pathlib import Path
import re
from unittest import mock

import fresh_pair_check
import growth_check
import growth_order
import growth_repeat
import save_check

REPO = Path(__file__).resolve().parents[2]
DERIVED = "build/alpha3-growth-seam/java/dev/afterfall/GrowthCheck.java"
BORDERS = (200, 201)
TRACE = re.compile(r"AF_ZCT_GROWTH trace part=(\d) ticket=(-?\d+),(-?\d+) chunks=(\S+)")
FIELDS = ("status", "blocks", "biomes", "structure references", "height maps", "order of references")
JUDGED = FIELDS[:4]
MAX_PROBLEMS = 200
ORDER_LOG = 'LogUtils.getLogger().info("AF_ZCT_GROWTH order part={} serial={}", PART, SERIAL);'
REPLACED = (
    ("import java.util.ArrayList;\n", "import java.util.ArrayList;\nimport java.util.Arrays;\n"),
    ("import java.util.Comparator;\n", "import java.util.Comparator;\nimport java.util.IdentityHashMap;\n"),
    ("import java.util.List;\n", "import java.util.List;\nimport java.util.Map;\n"),
    ("import net.minecraft.world.level.WorldDataConfiguration;\n",
     "import net.minecraft.world.level.WorldDataConfiguration;\n"
     "import net.minecraft.world.level.block.state.BlockState;\n"),
    ("int BORDER = 200;", 'int BORDER = Integer.getInteger("afterfall.growthBorder", 0);'),
    (ORDER_LOG,
     'require(SERIAL && (BORDER == 200 || BORDER == 201), "wrong order or border");\n'
     f"            {ORDER_LOG}\n"
     '            LogUtils.getLogger().info("AF_ZCT_GROWTH border part={} x={}", PART, BORDER);'),
    ("    private static int issued;\n",
     "    private static int issued;\n"
     "    private static int traced;\n"
     "    private static final Map<BlockState, Integer> HASHES = new IdentityHashMap<>();\n"),
    ("            if (chunks.getChunkNow(last.x, last.z) == null) return false;\n",
     "            if (chunks.getChunkNow(last.x, last.z) == null) return false;\n"
     "            if (traced < issued) {\n"
     "                traced = issued;\n"
     "                trace(chunks, last);\n"
     "            }\n"),
    ("                issued = 0;\n", "                issued = 0;\n                traced = 0;\n"),
    ("    /** Requests nothing. The complete west",
     "    /**\n"
     "     * Requests nothing, and runs while no other ticket is open. A ticket changes blocks up to two chunks away. After a\n"
     "     * reload a complete chunk only loads its direct neighbours, so the trace must not ask for more there.\n"
     "     */\n"
     "    private static void trace(ServerChunkCache chunks, ChunkPos last) {\n"
     "        int reach = PART == 2 && last.x <= BORDER ? 1 : 2;\n"
     "        var names = chunks.getLevel().registryAccess().registryOrThrow(Registries.STRUCTURE);\n"
     "        var found = new StringBuilder();\n"
     "        for (int x = last.x - reach; x <= last.x + reach; x++) {\n"
     "            for (int z = last.z - reach; z <= last.z + reach; z++) {\n"
     "                found.append(';').append(x).append(',').append(z).append(',');\n"
     "                var chunk = chunks.getChunk(x, z, ChunkStatus.EMPTY, false);\n"
     "                if (chunk == null) {\n"
     '                    found.append("missing");\n'
     "                    continue;\n"
     "                }\n"
     "                long blocks = 0, biomes = 0, references = 0, heights = 0, order = 0;\n"
     "                for (var section : chunk.getSections()) {\n"
     "                    for (int i = 0; i < 4096; i++) {\n"
     "                        var state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);\n"
     "                        blocks = 31 * blocks + HASHES.computeIfAbsent(state, key -> key.toString().hashCode());\n"
     "                    }\n"
     "                    for (int i = 0; i < 64; i++) {\n"
     "                        var biome = section.getNoiseBiome(i & 3, i >> 4, i >> 2 & 3);\n"
     "                        biomes = 31 * biomes + biome.getRegisteredName().hashCode();\n"
     "                    }\n"
     "                }\n"
     "                for (var entry : chunk.getAllReferences().entrySet()) {\n"
     "                    if (entry.getValue().isEmpty()) continue;\n"
     "                    long name = String.valueOf(names.getKey(entry.getKey())).hashCode();\n"
     "                    long sum = 0, sequence = 0;\n"
     "                    for (long value : entry.getValue()) {\n"
     "                        sum += value * value * 31 + value;\n"
     "                        sequence = 31 * sequence + value;\n"
     "                    }\n"
     "                    references += name * (31 + sum); // Structures come in any order here, so they are added up.\n"
     "                    order += name * (31 + sequence);\n"
     "                }\n"
     "                for (var entry : chunk.getHeightmaps()) { // Never getHeight, which would fill in missing maps.\n"
     "                    heights = 31 * heights + entry.getKey().name().hashCode();\n"
     "                    heights = 31 * heights + Arrays.hashCode(entry.getValue().getRawData());\n"
     "                }\n"
     "                found.append(chunk.getPersistedStatus());\n"
     "                for (long value : new long[] {blocks, biomes, references, heights, order}) {\n"
     "                    found.append(',').append(Long.toHexString(value));\n"
     "                }\n"
     "            }\n"
     "        }\n"
     '        LogUtils.getLogger().info("AF_ZCT_GROWTH trace part={} ticket={},{} chunks={}", PART, last.x, last.z, found.substring(1));\n'
     "    }\n\n"
     "    /** Requests nothing. The complete west"),
)


def derive(source):
    source = growth_order.derive(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The fixture of the growth order trial no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


@contextmanager
def border(column):
    """The frozen checks for a run with another last column before the pause. Their constants come back afterwards."""
    old = {key for key in growth_check.SITE if key[0] <= column}
    with mock.patch.multiple(growth_check, BORDER=column, OLD=old, NEW=growth_check.SITE - old):
        yield


def ring(x, z):
    return max(abs(x - growth_check.CENTER_X), abs(z - growth_check.CENTER_Z))


def compare_site(before, worlds):
    """Whole, staged and grown at once, in all 81 chunks. Return the differing places, block entities, and what is missing."""
    sides = [save_check.full_chunks(world) for world in worlds]
    found, entities, review = {}, ({}, {}, {}), []
    for x, z in sorted(growth_check.SITE):
        if any((x, z) not in side for side in sides):
            review.append(f"Chunk {(x, z)} is not complete in all three worlds")
            continue
        chunks = [save_check.parse(side[x, z]) for side in sides]
        for target, chunk in zip(entities, chunks):
            target.update((save_check.position(entity), entity) for entity in chunk.get("block_entities", []))
        raw = [growth_check.block_states(chunk) for chunk in chunks]
        if not raw[0].keys() == raw[1].keys() == raw[2].keys():
            review.append(f"Chunk {(x, z)} has other sections in each world")
        decoded = [save_check.decode(chunk) for chunk in chunks]
        for y in sorted(raw[0].keys() & raw[1].keys() & raw[2].keys()):
            if raw[0][y] == raw[1][y] == raw[2][y]:
                continue
            for i in range(4096):
                blocks = tuple(side[y](i) for side in decoded)
                if len(set(blocks)) > 1:
                    found[16 * x + i % 16, 16 * y + i // 256, 16 * z + i // 16 % 16] = blocks
    rows = {}
    for pos, (status, early) in growth_repeat.early_blocks(before, found).items():
        whole, staged, grown = found[pos]
        reason = (growth_order.SAME if staged == grown else growth_order.OPEN if staged == whole else
                  growth_order.STAGED if whole == grown else growth_order.ALL)
        rows[pos] = reason, whole, staged, grown, early, status
    return rows, entities, review


def check_core(target, core):
    """The frozen comparison of the inner 25 chunks and this one must have found the same places there."""
    outer, inner = (path.read_text(encoding="utf8").splitlines()[1:] for path in (target, core))
    places = [line.split("\t") for line in outer]
    if ["\t".join(row) for row in places if ring(int(row[0]) // 16, int(row[2]) // 16) <= 2] != inner:
        return ["The lists for 81 and for 25 chunks do not agree in the inner 25"]
    return []


def summarize(rows):
    """Every column is printed, also those without a difference, so a seam that only moved cannot be missed."""
    inner = Counter(pos[0] // 16 for pos in rows if ring(pos[0] // 16, pos[2] // 16) <= 2)
    for x in sorted({x for x, _ in growth_check.SITE}):
        here = {pos: row for pos, row in rows.items() if pos[0] // 16 == x}
        when = "finished before the pause" if x <= growth_check.BORDER else "finished after the pause"
        print(f"COLUMN {x}, {when}: {len(here)} places, {inner[x]} in the inner 25 chunks, {len(here) - inner[x]} outside them",
              dict(Counter(row[0] for row in here.values())), "chunks before the pause at", sorted({row[5] for row in here.values()}))
    rings = Counter(ring(pos[0] // 16, pos[2] // 16) for pos in rows)
    print("Places by distance from the middle chunk, 4 is the outer edge", {number: rings[number] for number in range(5)})
    return sum(inner.values()), len(rows) - sum(inner.values())


def read_trace(log, part):
    """Return ticket and chunk states of every step, and what is missing."""
    old, site = sorted(growth_check.OLD), sorted(growth_check.SITE)
    steps = []
    for number, x, z, chunks in TRACE.findall(log):
        states = {}
        for row in chunks.split(";"):
            a, b, *state = row.split(",")
            states[int(a), int(b)] = tuple(state)
        steps.append(((int(x), int(z)), states, int(number)))
    if [step[0] for step in steps] != {1: old, 2: site, 3: site, 4: old + site}[part] or {step[2] for step in steps} != {part}:
        return [], [f"Process {part}: the trace does not have every ticket once in the fixed order"]
    for (x, z), states, _ in steps:
        reach = 1 if part == 2 and x <= growth_check.BORDER else 2
        wanted = {(a, b) for a in range(x - reach, x + reach + 1) for b in range(z - reach, z + reach + 1)}
        if states.keys() != wanted or any(len(state) != len(FIELDS) for state in states.values()):
            return [], [f"Process {part}: the trace of ticket {(x, z)} lacks chunks"]
    return [step[:2] for step in steps], []


def compare_steps(label, pairs):
    """pairs has a ticket and the chunk states of two worlds. Return the chunks with a difference that counts."""
    first, chunks, compared = {}, {field: set() for field in FIELDS}, 0
    for ticket, left, right in pairs:
        for chunk in sorted(left.keys() & right.keys()):
            compared += 1
            for field, a, b in zip(FIELDS, left[chunk], right[chunk]):
                if a != b:
                    chunks[field].add(chunk)
                    first.setdefault(field, (ticket, []))
                    if first[field][0] == ticket:
                        first[field][1].append(f"{chunk} {a} and {b}")
    print(f"TRACE {label}: {compared} chunk states compared")
    for field in FIELDS:
        kind = "" if field in JUDGED else ", hidden state, not counted"
        if field in first:
            ticket, places = first[field]
            print(f"  {field}: {len(chunks[field])} chunks differ{kind}. First after ticket {ticket}: {'; '.join(places)}. "
                  f"All: {sorted(chunks[field])}")
        else:
            print(f"  {field}: always equal{kind}")
    return set().union(*(chunks[field] for field in JUDGED))


def check_trace(logs):
    """Return one line for each comparison with a difference, and what is missing."""
    traces, review = [], []
    for part, log in enumerate(logs, 1):
        steps, missing = read_trace(log, part)
        traces.append(steps)
        review += missing
    if review:
        return [], review
    first, second, whole, staged = traces
    count = len(growth_check.OLD)
    staged = [*staged[:count], *staged[2 * count:]]  # In between it asks again for the finished chunks.
    grown = [*first, *second[count:]]
    last, reloaded = {}, []
    for _, states in first:
        last.update(states)
    for ticket, states in second[:count]:
        reloaded.append((ticket, last, states))
    sides = (("last state before the restart against the first after it", reloaded),
             ("staged against grown", [(a[0], a[1], b[1]) for a, b in zip(staged, grown)]),
             ("whole against staged", [(a[0], a[1], b[1]) for a, b in zip(whole, staged)]))
    remain = []
    for label, pairs in sides:
        if chunks := compare_steps(label, pairs):
            outside = len(chunks - growth_check.SITE)
            remain.append(f"trace, {label}: {len(chunks)} chunks, {outside} of them outside the site")
    return remain, []


def judge(root, codes, target, core):
    """Return failures, what is missing, and a line for each kind of remaining difference."""
    print("--- Inner 25 chunks, the checks of the growth order trial")
    failures, review, count = growth_order.judge(root, codes, "serial", core)
    remain = [f"{count} differences in the checks of the inner 25 chunks"] if count else []
    logs = [growth_repeat.read(root / f"logs/part{part}.log") for part in (1, 2, 3, 4)]
    failures += [f"Process {part}: the log does not show border {growth_check.BORDER} once" for part, log in enumerate(logs, 1)
                 if len(re.findall(rf"AF_ZCT_GROWTH border part={part} x={growth_check.BORDER}\b", log)) != 1]
    before, *worlds = [root / name for name in ("copies/1", "saves/zct-whole", "saves/zct-staged", "saves/zct-grown")]
    if not all((world / "level.dat").is_file() for world in (before, *worlds)):
        return failures, review, remain
    try:
        print("--- All 81 chunks. First is the whole world, second the staged one without a restart, grown the one with a restart")
        rows, entities, missing = compare_site(before, worlds)
        review += missing
        growth_order.write_list(target, rows)
        failures += check_core(target, core)
        inner, outer = summarize(rows)
        growth_repeat.print_rows(rows)
        if rows:
            remain.append(f"{len(rows)} blocks in the 81 chunks, {inner} in the inner 25 and {outer} outside them")
        if outer and not inner:
            remain.append("THE SEAM ONLY MOVED. The inner 25 chunks are equal, but the rest of the site is not")
        for label, left, right in (("whole against staged", 0, 1), ("staged against grown", 1, 2)):
            print(f"Block entities in all 81 chunks, {label}. The shared rule prints 25")
            problems = fresh_pair_check.check_block_entities(entities[left], entities[right])
            for problem in problems[:MAX_PROBLEMS]:
                print(f"ENTITY {label}: {problem}")
            if problems:
                remain.append(f"{len(problems)} block entities in the 81 chunks, {label}")
        print("--- Trace")
        found, missing = check_trace(logs)
        remain += found
        review += missing
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The whole site could not be compared: {problem!r}")
    return failures, review, remain


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    for name, parts in (("strict", ("FIRST", "SECOND", "THIRD")), ("judge", ("FIRST", "SECOND", "THIRD", "FOURTH"))):
        command = commands.add_parser(name)
        command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
        command.add_argument("--border", type=int, choices=BORDERS, required=True, help="Last chunk column before the pause")
        command.add_argument("--exits", type=int, nargs=len(parts), required=True, metavar=parts)
        if name == "judge":
            command.add_argument("--list", type=Path, required=True, help="Text file for every differing place of the site")
            command.add_argument("--core", type=Path, required=True, help="The same for the inner 25 chunks")
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / growth_order.FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}, {len(growth_order.REPLACED)} and {len(REPLACED)} statements replaced")
        return 0
    with border(args.border):
        print(f"Finished before the pause: columns up to {args.border}, {len(growth_check.OLD)} of {len(growth_check.SITE)} chunks")
        if args.command == "strict":
            return growth_check.main([str(args.root), "--exits", *map(str, args.exits)])
        failures, review, remain = judge(args.root, args.exits, args.list, args.core)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    for problem in remain:
        print("REMAINS", problem)
    print(f"SEAM DIAGNOSIS, border {args.border}:", "FAILED" if failures else "INCOMPLETE" if review else
          "differences remain" if remain else "THE WHOLE SITE IS EQUAL, with and without a restart, and so is the trace")
    print("The strict verdict is not changed by this, and there is no waiver")
    return 1 if failures else 2 if review else 3 if remain else 0


if __name__ == "__main__":
    raise SystemExit(main())
