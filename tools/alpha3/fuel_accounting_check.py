"""Give the mandatory fuel verdict of a staged gun run, next to the strict check and never in place of it.

fuel_ledger.py judges every record of every visit. This check adds that each of the two known engines turned at least one
item into exactly its heat, and that no item left an engine between two saves in any other way.

  fuel_accounting_check.py build/alpha3GunCheck --game-exit 3    the full check, after the game script in the same job
  fuel_accounting_check.py --log build/alpha3-safe-travel.log    a kept log without its saves, never better than incomplete

Exit of the full check: the game script's own exit if that is not 0 or 3. Otherwise 8 fuel failed, 9 fuel evidence missing,
or again the game script's exit if the fuel passed. A strict failure therefore stays exit 3.
Exit with --log: 1 fuel failed, 2 incomplete. Reading saves requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path

import fuel_ledger
import reopen_check

ENGINES = ((1835, 69, 6899), (1835, 69, 6907))
FAILED, MISSING = 8, 9


def conversions(rows):
    """Return each use of an item in one visit as tick, items, heat gained and whether it is exact."""
    found = []
    for old, new in zip(rows, rows[1:]):
        used = old[3] - new[3]
        if not used or old[0] == "unloaded" or None in (old[2], new[2]):
            continue  # A change while unloaded is a failure of the ledger, not a use.
        heat = sum(fuel_ledger.UNITS.get(name, 0) * count for name, count in used.items())
        gained = new[2] - old[2]
        # In the tick of the change the engine may burn one unit or none.
        exact = sum(used.values()) == 1 and new[1] - old[1] == 1 and not new[3] - old[3] and heat > 0 and heat - gained in (0, 1)
        found.append((new[1], dict(used), gained, exact))
    return found


def stand_ins(rows):
    """Use the last record of each visit where a save is missing, so that the next visit is still compared with it."""
    return [{pos: ("saved", *seen[-1][1:]) for (visit, pos), seen in rows.items()
             if visit == number and seen[-1][0] in ("held", "unloaded") and seen[-1][2] is not None}
            for number in range(1, reopen_check.PASSES + 1)]


def judge(log, saves=None):
    """Return the failures and the missing evidence. Without saves something is always missing."""
    rows = fuel_ledger.read(log)
    ends = stand_ins(rows) if saves is None else saves
    failures, review, _ = fuel_ledger.check(log, ends)
    if saves is None:
        review.append("the saves were not compared, only the log was given")
    places = {pos for _, pos in rows} | {pos for save in ends for pos in save}
    if other := sorted(places - set(ENGINES)):
        review.append(f"unexpected engines at {other}")
    for pos in ENGINES:
        exact = 0
        for number, after in enumerate(ends, 1):
            uses = conversions(rows.get((number, pos), []))
            for tick, used, gained, good in uses:
                print(f"CONVERSION engine {pos}, visit {number}, tick {tick}: {used} gave {gained:g} units more, "
                      + ("exact" if good else "NOT EXACT"))
            exact += sum(use[3] for use in uses)
            if number == 1 or pos not in after or pos not in ends[number - 2]:
                continue  # The ledger reports a missing engine.
            gone = ends[number - 2][pos][3] - after[pos][3]
            proven = sum(use[3] for use in uses)
            print(f"REOPEN {number - 1} engine {pos}: {sum(gone.values())} items less in the save, {proven} exact conversions")
            if sum(gone.values()) != proven:
                (review if any(not use[3] for use in uses) or not uses else failures).append(
                    f"Engine {pos}, reopen {number - 1}: {dict(gone)} less in the save, but {proven} exact conversions")
        if not exact:
            review.append(f"Engine {pos}: no exact conversion of an item was recorded")
    return failures, review


def evidence(root):
    """Read the log and the three saves, or raise ValueError."""
    path = root / "logs/latest.log"
    copies = [root / "copies" / str(number) for number in range(1, reopen_check.PASSES + 1)]
    if not path.is_file() or not all((copy / "level.dat").is_file() for copy in copies):
        raise ValueError("the log or one of the saves is missing")
    return path.read_text(encoding="utf8", errors="replace"), [fuel_ledger.saved(copy) for copy in copies]


def final(game, failures, review):
    if game not in (0, 3):
        return game
    return FAILED if failures else MISSING if review else game


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, nargs="?", help="Stopped game directory with logs and copies")
    parser.add_argument("--game-exit", type=int, help="Exit code of the game script")
    parser.add_argument("--log", type=Path, help="Kept log of a run whose saves are gone")
    args = parser.parse_args(argv)
    if (args.root is None) == (args.log is None) or (args.root is None) != (args.game_exit is None):
        parser.error("Give either a folder with --game-exit, or --log alone")
    try:
        if args.log is None:
            failures, review = judge(*evidence(args.root))
        else:
            failures, review = judge(args.log.read_text(encoding="utf8", errors="replace"))
    except (KeyError, OSError, ValueError) as problem:
        failures, review = [], [f"the evidence could not be read: {problem!r}"]
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("FUEL VERDICT:", "FAIL" if failures else "INCOMPLETE" if review else "PASS")
    if args.log is not None:
        return 1 if failures else 2
    strict = {0: "passed", 3: "NOT PASSED, a strict or blood pack check failed. That result stays"}
    print(f"GAME SCRIPT exit {args.game_exit}:", strict.get(args.game_exit, "NOT PASSED"))
    return final(args.game_exit, failures, review)


if __name__ == "__main__":
    raise SystemExit(main())
