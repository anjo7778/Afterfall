"""Give the reconciled verdict of a ZCT gun trial next to its original one. Coal that was provably burned is accepted, nothing else.

User decision: normal coal use is accepted only if the recorded use and the elapsed ticks of each engine fully explain its
inventory and BurnTime, and nothing unrelated changed. Unexplained loss, duplication or missing evidence is rejected.

The original checks run before this, unchanged, and their failures are printed again. For their exit 3 this check requires:
- the fuel verdict passes, and every strict failure is one engine's recorded coal, see strict_reconcile.py;
- the blood pack check passes by itself, because exit 3 can also come from it;
- for each engine and reopen, start + 1600 per coal - burned = end, and each loaded tick is burning or idle, with the change
  of pace recorded. This is calculated here again, without the code of the ledger.
Sculk, other items, blocks, crashes and every other exit are never accepted.

Exit 0 original pass or accepted coal, 10 rejected, 11 evidence missing. Any original exit other than 0 or 3 is returned as
it is. Read-only, starts no game. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import blood_pack_check
import fuel_accounting_check as accounting
import fuel_ledger
import strict_reconcile
from strict_reconcile import COAL, HEAT

REJECTED, MISSING = 10, 11


def account(rows, before, after):
    """Follow one engine from the save before a visit to the save after it. Return a line of figures, failures and gaps."""
    if not rows or before is None or after is None:
        return None, [], ["no records or no save on both sides"]
    if None in [row[2] for row in (before, *rows, after)]:
        return None, [], ["a BurnTime is absent"]
    failures, review, used, burned, loaded = [], [], 0, 0, 0
    for old, new in zip(rows, rows[1:]):
        if old[0] == "unloaded":
            if old[2:] != new[2:]:
                failures.append(f"changed while unloaded, tick {old[1]} to {new[1]}")
            continue
        ticks, coal = new[1] - old[1], old[3][COAL] - new[3][COAL]
        units = old[2] + HEAT * coal - new[2]
        if (old[3] - new[3]).keys() - {COAL} or new[3] - old[3]:
            failures.append(f"items other than used coal changed, tick {old[1]} to {new[1]}")
        elif ticks < 0 or not 0 <= units <= ticks:
            failures.append(f"{units:g} units in {ticks} ticks, tick {old[1]} to {new[1]}")
        elif units not in (0, ticks) or coal and ticks != 1:
            review.append(f"a change was not recorded, tick {old[1]} to {new[1]}")
        used, burned, loaded = used + coal, burned + units, loaded + ticks
    if before[2:] != rows[0][2:] or rows[-1][2:] != after[2:]:
        failures.append("the records do not start and end with the saved fuel")
    if before[2] + HEAT * used - burned != after[2] or before[3] - after[3] != +Counter({COAL: used}):
        failures.append(f"{before[2]:g} + {used} x {HEAT} - {burned:g} is not {after[2]:g}, or the inventory does not fit")
    return (f"{before[2]:g} + {used} x {HEAT} - {burned:g} = {after[2]:g}, {loaded} ticks loaded = {burned:g} burning "
            f"+ {loaded - burned:g} idle"), failures, review


def evaluate(root):
    """Judge an original exit 3. That exit already means that the client, origin, loader and travel or guard check passed."""
    failures, review, strict = strict_reconcile.reconcile(root, 0)
    log, saves = accounting.evidence(root)
    for problem in strict:
        print("ORIGINAL STRICT FAILURE, kept:", problem)
    if not strict:
        failures.append("the strict check has no failure, so exit 3 came from something else")
    for found, problems in zip((failures, review), blood_pack_check.judge(log)):
        found += [f"Blood pack: {problem}" for problem in problems]
    rows = fuel_ledger.read(log)
    for pos in accounting.ENGINES:
        for number in range(1, len(saves)):
            line, wrong, gaps = account(rows.get((number + 1, pos), []), saves[number - 1].get(pos), saves[number].get(pos))
            place = f"engine {pos}, reopen {number}"
            if line:
                print(f"ACCOUNT {place}: {line}")
            failures += [f"{place}: {problem}" for problem in wrong]
            review += [f"{place}: {problem}" for problem in gaps]
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    parser.add_argument("--game-exit", type=int, required=True, help="Exit of alpha3-fuel-accounting.sh")
    args = parser.parse_args(argv)
    original = args.game_exit
    if original != 3:
        print(f"ORIGINAL VERDICT: exit {original},", "NOT PASSED" if original else "passed")
        print("RECONCILED VERDICT:", f"NOT PASSED, exit {original} is never accepted" if original else
              "PASS, unchanged. No coal had to be accepted, so the reconciliation was not tried")
        return original
    try:
        failures, review = evaluate(args.root)
    except (KeyError, OSError, ValueError) as problem:
        failures, review = [], [f"The evidence could not be read: {problem!r}"]
    for problem in failures:
        print("REJECTED", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("ORIGINAL VERDICT: exit 3, NOT PASSED. It stays as it is")
    print("RECONCILED VERDICT:", "FAIL" if failures else "INCOMPLETE, not a pass" if review else
          "PASS, every strict failure is coal that the engine provably burned")
    return REJECTED if failures else MISSING if review else 0


if __name__ == "__main__":
    raise SystemExit(main())
