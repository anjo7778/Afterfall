"""Which fresh seed puts a new player near a ZCT street? Reads the logs of SeedPreflight.java, one process and world per seed.

Usage: arrival_seed_check.py ROOT SEED:EXIT [SEED:EXIT ...]. Read-only.
Exit 0 at least one seed has a street near a possible arrival, 1 a run failed and none was found, 2 a run is incomplete and none was
found, 3 all runs are good and none was found. Every seed is printed. No exit is a release, and none is an observation of zombies.
"""
import argparse
from pathlib import Path
import re

NEOFORGE = "21.1.262"
EVENT = re.compile(r"AF_SEED (start|arrival|result|done)\b ?(.*)")


def fields(text):
    return dict(part.split("=", 1) for part in text.split() if "=" in part)


def judge(log, seed, code):
    """Return (kind, text, share) with kind street, none, incomplete or failed."""
    found = {}
    for kind, text in EVENT.findall(log):
        # A result starts with its own name instead of a field.
        found.setdefault(kind, []).append(text.strip())
    results = re.findall(r"AF_SEED result=(\w+) ?(.*)", log)
    if code:
        return "failed", f"exit {code}, results {[name for name, _ in results]}", 0
    if any(len(found.get(kind, [])) != 1 for kind in ("start", "arrival", "done")) or len(results) != 1:
        return "failed", "exit 0 without one complete record", 0
    start, arrival = fields(found["start"][0]), fields(found["arrival"][0])
    if start.get("neoforge") != NEOFORGE or {start.get("seed"), arrival.get("seed")} != {str(seed)}:
        return "failed", f"another loader or seed: {start}, {arrival}", 0
    name, text = results[0]
    place = f"arrived at {arrival['x']} {arrival['y']} {arrival['z']}, world spawn {arrival['spawn']}, radius {arrival['radius']}"
    if name == "no_city":
        return "none", f"{place}: no ZCT city where a player can arrive", 0
    if name != "measured":
        return "incomplete", f"{place}: {name} {text}", 0
    row = fields(text)
    possible, fit = int(row["possible"]), int(row["fit"])
    if not 0 <= fit <= possible or not possible:
        return "incomplete", f"{place}: {fit} of {possible} columns make no sense", 0
    told = f"{place}: city, street from {fit} of {possible} possible columns, from this one {row['actual']}, refused for the city {row['without_city']}"
    return "street" if fit else "none", told + (f", {text[text.index('site='):]}" if row["actual"] == "true" else ""), fit / possible


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with its logs")
    parser.add_argument("runs", nargs="+", metavar="SEED:EXIT")
    args = parser.parse_args(argv)
    rows = []
    for run in args.runs:
        seed, code = map(int, run.split(":"))
        path = args.root / f"logs/seed-{seed}.log"
        rows.append((seed, *judge(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "", seed, code)))
        print(f"{seed} {rows[-1][1].upper()} {rows[-1][2]}")
    kinds = [kind for _, kind, _, _ in rows]
    print({kind: kinds.count(kind) for kind in ("street", "none", "incomplete", "failed")})
    if "street" in kinds:
        seed, _, _, share = max(rows, key=lambda row: (row[3], -row[0]))
        print(f"SEED PREFLIGHT: CANDIDATE {seed}. About {share:.0%} of new arrivals would have a street. The next world draws its own position")
        return 0
    code = 1 if "failed" in kinds else 2 if "incomplete" in kinds else 3
    print("SEED PREFLIGHT:", {1: "FAILED", 2: "INCOMPLETE", 3: "NO CANDIDATE in this group"}[code])
    return code


if __name__ == "__main__":
    raise SystemExit(main())
