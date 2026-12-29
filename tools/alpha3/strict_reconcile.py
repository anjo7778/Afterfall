"""Reconcile the failures of the strict gun check with recorded fuel use, one by one. By itself a diagnosis, never a gate.
Only the separate reconciled verdict of a ZCT trial builds on it. No original check or script may.

gun_city_check.py runs unchanged and keeps its verdict. This tool then asks whether its failures are exactly the coal that
the two known engines burned, and nothing else:
- The fuel verdict must pass, so every missing coal has its recorded conversion and every unit of heat is accounted for.
- An engine may differ between two saves only in BurnTime and in that number of plain coal, taken from the slot it was in.
- Every other block entity in the two vehicle boxes must be the same in all its data, also where the strict check only prints
  REVIEW.
- Each strict failure must be one that such an engine causes, and each such engine must have caused it.

Read-only, starts no game. Exit 0 reconciled, 1 something is unexplained, 2 evidence missing. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path

import fuel_accounting_check as accounting
import gun_city_check
import save_check
from reopen_check import ENGINE, PASSES, SCOPES

COAL, HEAT = "minecraft:coal", 1600


def take(tag, path, found):
    """Count a stack of plain coal by its place and slot. Coal with any extra data is not plain and stays in the comparison."""
    if not (isinstance(tag, dict) and str(tag.get("id")) == COAL and tag.keys() <= {"id", "count", "Slot", "components"}
            and not tag.get("components")):
        return False
    found[path, int(tag.get("Slot", -1))] += int(tag.get("count", 1))
    return True


def without_coal(tag, path, found):
    """A comparable copy of a tag without its plain coal, which is counted in found."""
    if isinstance(tag, dict):
        return tuple(sorted((str(key), () if take(value, f"{path}.{key}", found) else without_coal(value, f"{path}.{key}", found))
                            for key, value in tag.items()))
    if isinstance(tag, list):
        return tuple(without_coal(value, path + "[]", found) for value in tag if not take(value, path + "[]", found))
    return save_check.plain(tag)


def fields(before, after):
    return sorted({f"{path} {kind}" for path, kind, *_ in save_check.differences(before, after)})


def check_engine(before, after, used):
    """Return what differs beyond BurnTime and the given number of coal."""
    counts = Counter(), Counter()
    slot, left = before.get("Inventory"), after.get("Inventory")
    # The engine removes this key with its last coal. The count below must still match the recorded use.
    if (isinstance(slot, dict) and isinstance(left, dict) and "item" in slot and "item" not in left
            and take(slot["item"], ".Inventory.item", counts[0])):
        before = {**before, "Inventory": {key: value for key, value in slot.items() if key != "item"}}
    old, new = (without_coal({key: value for key, value in entity.items() if key != "BurnTime"}, "", found)
                for entity, found in zip((before, after), counts))
    problems = []
    if old != new:
        problems.append(f"other data changed, see {fields(before, after)}")
    if added := counts[1] - counts[0]:
        problems.append(f"coal was added or moved: {dict(added)}")
    if (gone := sum(counts[0].values()) - sum(counts[1].values())) != used:
        problems.append(f"{gone} plain coal gone, but {used} used")
    return problems


def entities(world):
    """All block entities in the two vehicle boxes."""
    chunks, found = save_check.full_chunks(world), {}
    boxes = SCOPES["full"]["boxes"]
    for x0, _, z0, x1, _, z1 in boxes:
        for key in ((x, z) for x in range(x0 // 16, x1 // 16 + 1) for z in range(z0 // 16, z1 // 16 + 1)):
            for entity in save_check.parse(chunks[key]).get("block_entities", []):
                pos = save_check.position(entity)
                if any(all(low <= v <= high for low, v, high in zip(box[:3], pos, box[3:])) for box in boxes):
                    found[pos] = entity
    return found


def reconcile(root, code):
    """Return what is unexplained, the missing evidence and the strict failures."""
    log, saves = accounting.evidence(root)
    fuel = accounting.judge(log, saves)
    failures, review = ([f"Fuel verdict: {problem}" for problem in problems] for problems in fuel)
    with redirect_stdout(StringIO()):  # The strict report is printed by its own run.
        strict, incomplete = gun_city_check.judge(root, code)
    review += [f"Strict check incomplete: {problem}" for problem in incomplete]
    expected = Counter()
    worlds = [entities(root / "copies" / str(number)) for number in range(1, PASSES + 1)]
    for number, (before, after) in enumerate(zip(worlds, worlds[1:]), 1):
        for pos in sorted(before.keys() & after.keys()):  # A missing or new one is a strict failure that nothing explains.
            old, new = before[pos], after[pos]
            place = f"Reopen {number}: {old['id']} at {pos}"
            if pos not in accounting.ENGINES:
                if save_check.plain(old) != save_check.plain(new):
                    failures.append(f"{place} changed: {fields(old, new)}")
                continue
            if pos not in saves[number - 1] or pos not in saves[number]:
                review.append(f"{place} has no readable fuel in both saves")
                continue
            (_, _, start, held), (_, _, end, left) = saves[number - 1][pos], saves[number][pos]
            gone = held - left
            if start is None or end is None or gone.keys() - {COAL}:
                failures.append(f"{place} used something other than coal, or has no BurnTime: {dict(gone)}")
                continue
            used = gone[COAL]
            if problems := check_engine(old, new, used):
                failures += [f"{place}: {problem}" for problem in problems]
                continue
            print(f"ENGINE {place}: {start:g} + {HEAT * used} - {start + HEAT * used - end:g} burned = {end:g}, {used} coal used")
            if used:
                expected[f"Reopen {number}: {ENGINE} at {pos} lost or altered stored {[(COAL, used)]}"] += 1
                if "Items" in old:
                    expected[f"Reopen {number}: Contents at {pos} changed"] += 1
    found = Counter(strict)
    failures += [f"Strict failure without an explanation: {problem}" for problem in (found - expected).elements()]
    failures += [f"The strict check did not report: {problem}" for problem in (expected - found).elements()]
    for problem in (found & expected).elements():
        print("EXPLAINED", problem)
    return failures, review, strict


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of a gun run with the fuel recorder")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client, as given to the strict check")
    args = parser.parse_args(argv)
    try:
        failures, review, strict = reconcile(args.root, args.exit)
    except (KeyError, OSError, ValueError) as problem:
        failures, review, strict = [], [f"The evidence could not be read: {problem!r}"], None
    for problem in failures:
        print("UNEXPLAINED", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("RECONCILIATION:", "FAIL" if failures else "INCOMPLETE" if review else "PASS")
    print("STRICT VERDICT, unchanged:", "not available" if strict is None else
          f"NOT PASSED, {len(strict)} failures" if strict else "no failures")
    return 1 if failures else 2 if review else 0


if __name__ == "__main__":
    raise SystemExit(main())
