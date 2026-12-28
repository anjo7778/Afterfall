"""Judge the engine fuel of a city state run that includes the opt-in fuel fix. state_check.py judges everything else.

Uses the rules of fuel_continuity.py, reopen_check.py and engine_fix_check.py unchanged, for all three visits:
the save must hold the last live value, a reopened engine must load exactly that value, and it may only burn down.
Read-only. Exit 0 pass, 3 fuel not continuous or not proven, 4 fuel is right but the fix did not act in every reopened
visit, or acted outside its scope. Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path

import engine_fix_check
import fuel_continuity
import reopen_check

FULL = reopen_check.SCOPES["full"]


def judge(root):
    """Return the problems of the fuel and of the fix, each as failures and missing evidence."""
    path = root / "logs/latest.log"
    copies = [root / "copies" / str(number) for number in range(1, reopen_check.PASSES + 1)]
    if not path.is_file() or not all((copy / "level.dat").is_file() for copy in copies):
        return ([], ["The log or one of the three saves is missing, so the fuel was not judged"]), ([], [])
    log = path.read_text(encoding="utf8", errors="replace")
    try:
        saves = [reopen_check.engines(copy, FULL["boxes"]) for copy in copies]
    except (KeyError, OSError, ValueError) as problem:
        return ([], [f"The saves could not be read: {problem!r}"]), ([], [])
    parts = [fuel_continuity.check(log, saves, FULL["engines"]), reopen_check.check_fuel(log, saves, FULL["engines"])]
    fuel = tuple([problem for part in parts for problem in part[kind]] for kind in (0, 1))
    return fuel, engine_fix_check.check(log, reopen_check.PASSES)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs and copies")
    fuel, fix = judge(parser.parse_args(argv).root)
    for label, (failures, review) in (("Fuel", fuel), ("Fuel fix", fix)):
        for problem in failures:
            print(f"FAIL {label}: {problem}")
        for problem in review:
            print(f"INCOMPLETE {label}: {problem}")
    if any(fuel):
        return 3
    print("Fuel continuity holds: every save has the last live value, and every reopen started from it")
    if any(fix):
        print("NOTE Opening a barrel also marks its chunk. If the game wrote the engines itself, the fix had nothing to do")
        return 4
    print("PASS fuel continuity, and the fix acted in both reopened visits. Orderly exits only")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
