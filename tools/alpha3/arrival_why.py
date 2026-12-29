"""Why does no ZCT street fit near a natural arrival? Sums of reasons only, no positions. A diagnosis, it changes no verdict.

prepare                         Write build/arrivalWhy, the unchanged SeedPreflight.java plus one log line from StreetReasons.java.
report ROOT SEED:EXIT [...]     The strict verdict of arrival_seed_check.py for each seed, then the sums. Read-only.

Exit 0 every seed has its sums, whether or not a street fits, 1 a run failed, 2 sums are missing. No exit names a candidate.
"""
from pathlib import Path
import re
import sys

import arrival_seed_check

REPO = Path(__file__).resolve().parents[2]
SOURCE = REPO / "src/arrivalseed/java/dev/afreach/SeedPreflight.java"
TARGET = REPO / "build/arrivalWhy/java/dev/afreach/SeedPreflight.java"
BEFORE = "                    if (actual != null) stage = Stage.SEARCHING;\n"
AFTER = """                    if (actual != null) {
                        LogUtils.getLogger().info("AF_SEED_WHY {}", StreetReasons.explain(land, home.getX(), home.getY(), home.getZ()));
                        stage = Stage.SEARCHING;
                    }
"""
RULES = ("gray_center", "gray_plus_2", "gray_minus_2", "light_plus_8", "light_minus_8", "andesite_near", "andesite_far", "not_open", "not_shared")


def derived(text):
    if text.count(BEFORE) != 1:
        raise ValueError("SeedPreflight.java has changed. Review the added line first")
    return text.replace(BEFORE, AFTER)


def explain(log):
    """Return the sums of one log and what they say, or None."""
    lines = re.findall(r"AF_SEED_WHY (.+)", log)
    if len(lines) != 1 or lines[0].strip() == "unloaded":
        return None
    row = arrival_seed_check.fields(lines[0])
    same = row.pop("same_elevation")
    row = {name: int(value) for name, value in row.items()}
    if not row["lanes"] or row["not_gray"] + row["not_level"] + row["level"] != row["lanes"]:
        return None
    if row["fits"]:
        text = "A street fits"
    elif row["turned"]:
        text = "The known street is there, but it is mirrored or runs the other way"
    elif row["not_gray"] == row["lanes"]:
        text = "No six gray concrete cells in a row. The road here has another material, or there is none in the ring"
    elif not row["level"]:
        text = "Gray concrete, but never six level cells"
    else:
        always = [name for name in RULES if row[name] == row["level"]]
        text = f"Gray lanes, but the street around them differs. The best lane has {row['closest']} of 166 cells wrong. Broken by every lane: {always or 'no single rule'}"
    return row, same, text


def report(root, runs):
    strict, missing = [], 0
    for run in runs:
        seed, code = map(int, run.split(":"))
        path = root / f"logs/seed-{seed}.log"
        log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
        kind = arrival_seed_check.judge(log, seed, code)[0]
        strict.append(kind)
        print(f"{seed} strict verdict {kind.upper()}")
        found = explain(log)
        if found is None:
            missing += 1
            print("  no sums. Without a ZCT structure at the arrival, the search never starts")
            continue
        row, same, text = found
        print(f"  {text}\n  {row}\n  a gray lane at the height of the player: {same}")
    code = 1 if "failed" in strict else 2 if missing or "incomplete" in strict else 0
    print("ARRIVAL REASONS:", ("COMPLETE", "FAILED", "INCOMPLETE")[code])
    return code


def main(argv):
    if argv == ["prepare"]:
        TARGET.parent.mkdir(parents=True)
        TARGET.write_text(derived(SOURCE.read_text(encoding="utf8")), encoding="utf8", newline="\n")
        return 0
    if len(argv) > 2 and argv[0] == "report":
        return report(Path(argv[1]), argv[2:])
    raise SystemExit(__doc__)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
