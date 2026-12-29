"""The growth seam trial with one background worker. Shows whether threads cause the differences between equal runs.

prepare       Write the fixture of growth_seam.py, which now also logs the number of workers and the time for each stage.
workers ROOT  Exit 0 if all four processes really had one worker, otherwise 1. Prints the times.
kinds LIST    Count the kinds of differing blocks for each chunk, from a list file of growth_seam.py. Also reads older lists.

The worlds are judged by growth_seam.py, unchanged. Minecraft reads max.bg.threads once when it starts, so it holds for the
whole process, never for one site. It belongs in a separate preparation run, not in the game that people play.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import growth_order
import growth_repeat
import growth_seam

REPO = Path(__file__).resolve().parents[2]
WORKERS = re.compile(r"AF_ZCT_GROWTH workers part=(\d) count=(\d+)")
TIMES = re.compile(r"AF_ZCT_GROWTH time part=(\d) chunks=(\d+) ms=(\d+)")
MAX_KINDS = 8  # For each chunk and reason.
BORDER_LOG = 'LogUtils.getLogger().info("AF_ZCT_GROWTH border part={} x={}", PART, BORDER);'
READY_LOG = 'LogUtils.getLogger().info("AF_ZCT_GROWTH ready part={} chunks={}", PART, wanted.size());'
REPLACED = (
    ("import java.util.Map;\n", "import java.util.Map;\nimport java.util.concurrent.ForkJoinPool;\n"),
    ("import net.minecraft.client.Minecraft;\n", "import net.minecraft.Util;\nimport net.minecraft.client.Minecraft;\n"),
    (BORDER_LOG,
     f"{BORDER_LOG}\n"
     '            LogUtils.getLogger().info("AF_ZCT_GROWTH workers part={} count={}", PART,\n'
     "                    Util.backgroundExecutor() instanceof ForkJoinPool pool ? pool.getParallelism() : 0);"),
    (READY_LOG,
     f"{READY_LOG}\n"
     '            LogUtils.getLogger().info("AF_ZCT_GROWTH time part={} chunks={} ms={}", PART, wanted.size(),\n'
     "                    (System.nanoTime() - began) / 1_000_000);"),
)


def derive(source):
    source = growth_seam.derive(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The fixture of the growth seam trial no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def check_workers(root):
    logs = [growth_repeat.read(root / f"logs/part{part}.log") for part in (1, 2, 3, 4)]
    for part, log in enumerate(logs, 1):
        for number, chunks, ms in TIMES.findall(log):
            print(f"Process {number}: {chunks} chunks complete {int(ms) / 1000:.1f} s after the world was started, trace included")
    return [f"Process {part}: expected one background worker, the log shows {WORKERS.findall(log)}"
            for part, log in enumerate(logs, 1) if WORKERS.findall(log) != [(str(part), "1")]]


def list_kinds(path):
    """Counts only. Every place stays in the list file."""
    chunks = {}
    for line in path.read_text(encoding="utf8").splitlines()[1:]:
        x, _, z, reason, *blocks = line.split("\t")
        kind = " > ".join(block.split("[")[0].removeprefix("minecraft:") for block in blocks[:3])
        chunks.setdefault((int(x) // 16, int(z) // 16, reason), Counter())[kind] += 1
    print("Kinds as whole > staged > grown")
    for (x, z, reason), kinds in sorted(chunks.items()):
        shown = kinds.most_common(MAX_KINDS)
        print(f"KINDS {(x, z)} {reason}: {sum(kinds.values())} places, {len(kinds)} kinds, first {len(shown)}: "
              + ", ".join(f"{count}x {kind}" for kind, count in shown))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    commands.add_parser("workers").add_argument("root", type=Path, help="Stopped game directory with logs")
    commands.add_parser("kinds").add_argument("list", type=Path, help="A -blocks.tsv file")
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / growth_order.FROZEN).read_text(encoding="utf8"))
        target = REPO / growth_seam.DERIVED  # Where the unchanged init script of the seam trial looks for it.
        target.parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        target.write_text(text, encoding="utf8")
        print(f"Wrote {growth_seam.DERIVED} with worker count and times")
        return 0
    if args.command == "kinds":
        list_kinds(args.list)
        return 0
    failures = check_workers(args.root)
    for problem in failures:
        print("FAIL", problem)
    if not failures:
        print("All four processes had one background worker")
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(main())
