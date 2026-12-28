"""Judge the two runs of tools/alpha3-fresh-pair-check.sh and write a short summary for the reviewer.

Checks that two separate game processes each made one world, then leaves the comparison to fresh_pair_check.py.
Reads the worlds and logs, writes only the summary. Exit 0 pass, 1 failure, 2 incomplete evidence.
Requires nbtlib 2.0.4.
"""
import argparse
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path

import fresh_pair_check
from reopen_check import check_log
from restart_check import PROCESS

MEASURED = ("Seed ", "Pack files", "Block entities in", "Complete chunks", "Different block states", "Unopened containers",
            "Glue entities")
LIMITS = """- One pair, one seed and one site. Other seeds and cities are not covered.
- Blocks, vehicle parts and their stored items: 25 chunks, blocks at Y 48 to 159 only.
- Containers with their loot tables and seeds: every chunk that is complete in both worlds.
- Glue and loot carried by entities: every saved entity record, also in chunks that are not complete.
- No container was opened. Rolled loot is random and does not have to match.
- Engine fuel, cannon directions and the number of other entities are listed above if they differ, never judged.
- Not covered: driving vehicles, TaCZ, an installed client, multiplayer and performance.
"""


def check_processes(logs):
    """Each world must come from its own game, and the second game must start after the first one."""
    found = [PROCESS.findall(log) for log in logs]
    print("Processes, part, id and start time", found)
    if [[row[0] for row in rows] for rows in found] != [["1"], ["1"]]:
        return ["The logs do not show one fresh start for each world"]
    if int(found[1][0][2]) <= int(found[0][0][2]):
        return ["The second world did not come from a later game process"]
    return []


def judge(root, codes):
    """Return the failures and what is missing for a pass."""
    failures, review, logs = [], [], []
    for number in (1, 2):
        path = root / str(number) / "logs/latest.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
        if number > len(codes):
            failures.append(f"World {number}: the game was not started")
            continue
        for target, problems in zip((failures, review), check_log(logs[-1], codes[number - 1], "full", [1], "DONE part=1")):
            target.extend(f"World {number}: {problem}" for problem in problems)
    if len(codes) == 2:
        failures += check_processes(logs)
    worlds = [root / str(number) / "copies/1" for number in (1, 2)]
    if not all((world / "level.dat").is_file() for world in worlds):
        return failures + ["Not both saves exist, so nothing was compared"], review
    try:
        result = fresh_pair_check.check(*worlds, "full")
    except (KeyError, OSError, ValueError) as problem:
        result = [f"The worlds could not be compared: {problem!r}"], []
    return failures + result[0], review + result[1]


def unjudged(lines, limit=60):
    """The REVIEW lines with their indented details."""
    kept, inside = [], False
    for line in lines:
        inside = line.startswith("REVIEW") or inside and line.startswith("  ")
        if inside:
            kept.append(line)
    if len(kept) > limit:
        kept[limit:] = [f"{len(kept) - limit} more lines in the full report"]
    return kept


def summary(result, failures, review, output):
    """Markdown for a person. Tool output goes into code blocks, so nothing in it is read as formatting."""
    lines = output.splitlines()
    meaning = {"PASS": "Both worlds have the same known buildings, vehicle parts, glue, unopened loot tables and seeds.",
               "FAIL": "At least one check failed. Read the failures before any repeat.",
               "INCOMPLETE": "No failure, but this is not a pass. A person must read the open points."}[result]
    parts = ["## Two fresh ZCT worlds, seed 7211, seven-mod vehicle profile", f"**{result}.** {meaning}"]
    for title, rows in (("Failures", failures), ("Needs a person", review),
                        ("Measured", [line for line in lines if line.startswith(MEASURED)]),
                        ("Differences that are not judged", unjudged(lines))):
        parts.append(f"### {title}")
        parts.append("```text\n" + "\n".join(rows).replace("```", "'''") + "\n```" if rows else "None.")
    return "\n\n".join([*parts, "### Limits", LIMITS])


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Folder with the two stopped game directories 1 and 2")
    parser.add_argument("--exits", type=int, nargs="+", required=True, help="Exit codes of the games that were started")
    parser.add_argument("--summary", type=Path, required=True, help="Markdown file to write")
    args = parser.parse_args(argv)
    out = StringIO()
    with redirect_stdout(out):
        failures, review = judge(args.root, args.exits)
    result = "FAIL" if failures else "INCOMPLETE" if review else "PASS"
    print(out.getvalue(), end="")
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("Result:", result)
    args.summary.write_text(summary(result, failures, review, out.getvalue()), encoding="utf8")
    return {"PASS": 0, "FAIL": 1, "INCOMPLETE": 2}[result]


if __name__ == "__main__":
    raise SystemExit(main())
