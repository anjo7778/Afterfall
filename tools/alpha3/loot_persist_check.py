"""Judge opened loot containers across two reopens of one ZCT world, made by LootCheck.java.

No item may appear, vanish or change, and no opened container may get its loot table or new loot back.
Compares the live data of each visit with the stopped saves. Building and container checks come from save_check.py.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import save_check
from reopen_check import PASSES, SCOPES, check_log


def live(root, name):
    """The containers and the player's inventory that the game held at one moment."""
    import nbtlib

    containers, player = {}, None
    for path in sorted((root / "live" / name).glob("*.nbt")):
        data = nbtlib.load(path)
        if path.stem == "player":
            player = data["Inventory"]
        else:
            containers[tuple(map(int, path.stem.split("_")))] = data
    return containers, player


def disk(world, places):
    """The same containers and inventory in a stopped save."""
    import nbtlib

    chunks, found = save_check.full_chunks(world), {}
    for key in {(x // 16, z // 16) for x, _, z in places}:
        if key in chunks:
            for entity in save_check.parse(chunks[key]).get("block_entities", []):
                if save_check.position(entity) in places:
                    found[save_check.position(entity)] = entity
    return found, nbtlib.load(world / "level.dat")["Data"]["Player"]["Inventory"]


def state(entity):
    """Everything that must stay exact: type, loot table, seed, slots and any other stored item."""
    return (str(entity["id"]), save_check.loot(entity), save_check.plain(entity.get("Items", [])),
            save_check.payloads(entity))


def brief(entity):
    return save_check.loot(entity) or save_check.stacks(entity.get("Items", [])) or "empty"


def units(containers, inventory=()):
    """Count all items by id and components, in any slot."""
    total = save_check.payloads(inventory, False)
    for entity in containers.values():
        total += save_check.payloads(entity)
    return total


def same(label, want, got):
    """Require the same containers and inventory, each as (containers, inventory)."""
    problems = []
    for pos in sorted(want[0].keys() | got[0].keys()):
        a, b = want[0].get(pos), got[0].get(pos)
        if a is None or b is None:
            problems.append(f"{label}: container at {pos} {'is new' if a is None else 'is missing'}")
        elif state(a) != state(b):
            problems.append(f"{label}: container at {pos} changed from {brief(a)} to {brief(b)}")
    if want[1] is None or got[1] is None:
        problems.append(f"{label}: no player inventory")
    elif save_check.plain(want[1]) != save_check.plain(got[1]):
        problems.append(f"{label}: player inventory changed from {save_check.stacks(want[1])} to {save_check.stacks(got[1])}")
    return problems


def check(root, kinds, boxes):
    """Return the failures and what is missing for a pass."""
    failures, review = [], []
    fresh, opened, left = (live(root, "1-" + moment) for moment in ("fresh", "opened", "left"))
    places, targets = fresh[0].keys(), opened[0].keys()

    def tables(chosen):
        return Counter(save_check.loot(fresh[0][pos])[0].rsplit("/", 1)[-1] for pos in chosen
                       if save_check.loot(fresh[0][pos]))

    print("Containers in the fresh world", dict(tables(places)), " opened", dict(tables(targets & places)))
    if dict(tables(places)) != kinds:
        failures.append(f"The fresh site differs from the earlier trials: expected {kinds}, found {dict(tables(places))}")
    if targets - places:
        failures.append(f"Opened containers that were not in the fresh world: {sorted(targets - places)}")
    for kind in kinds:
        if not 0 < tables(targets & places)[kind] < tables(places)[kind]:
            review.append(f"Needs both opened and closed containers with table {kind}")

    # First visit: opening rolls the loot once, and taking items only moves them.
    for pos in sorted(targets):
        if save_check.loot(opened[0][pos]):
            failures.append(f"First opening: container at {pos} still has {save_check.loot(opened[0][pos])}")
    closed = places - targets
    failures += same("Not opened in the first visit", ({pos: fresh[0][pos] for pos in closed}, []),
                     ({pos: left[0][pos] for pos in closed & left[0].keys()}, []))
    before = units(opened[0], fresh[1] or [])
    after = units({pos: left[0][pos] for pos in targets & left[0].keys()}, left[1] or [])
    print("Items after opening", sum(before.values()), " after taking some", sum(after.values()),
          " held by the player", sum(units({}, left[1] or []).values()))
    if before != after:
        gone, extra = ([(name, count) for (_, name, _), count in part.items()] for part in (before - after, after - before))
        failures.append(f"First visit: items not conserved, lost {gone}, gained {extra}")
    filled = [pos for pos in targets & left[0].keys() if save_check.payloads(opened[0][pos])]
    taken = [pos for pos in filled if not save_check.payloads(left[0][pos])]
    print("Opened with items", len(filled), " emptied by the player", sorted(taken))
    if not taken:
        review.append("No container with items was emptied, so loot coming back into an empty one was not tested")
    if len(filled) == len(taken):
        review.append("No opened container kept its items, so stored loot was not tested")

    # Every save must hold the last live state, and every reopen must start from that save.
    saves = [root / "copies" / str(number) for number in range(1, PASSES + 1)]
    stored = None
    for number, world in enumerate(saves, 1):
        end = live(root, f"{number}-left")
        if number > 1:
            start, again = live(root, f"{number}-loaded"), live(root, f"{number}-opened")
            failures += same(f"Visit {number}, loading", stored, start)
            failures += same(f"Visit {number}, opening again",
                             ({pos: stored[0][pos] for pos in targets & stored[0].keys()}, []), (again[0], []))
            failures += same(f"Visit {number}, leaving", start, end)
        stored = disk(world, places)
        failures += same(f"Visit {number}, save", end, stored)
        print(f"Visit {number}: items in opened containers and inventory",
              sum(units({pos: stored[0][pos] for pos in targets & stored[0].keys()}, stored[1]).values()))
    for number, (first, second) in enumerate(zip(saves, saves[1:]), 1):
        print(f"--- Reopen {number}: copy {number} against copy {number + 1}")
        failures += [f"Reopen {number}: {problem}" for problem in save_check.check(first, second, boxes)]
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    path = args.root / "logs/latest.log"
    log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
    failures, review = check_log(log, args.exit, "zct")
    if all((args.root / "copies" / str(number) / "level.dat").is_file() for number in range(1, PASSES + 1)):
        try:
            results = check(args.root, SCOPES["zct"]["loot"], SCOPES["zct"]["boxes"])
        except (KeyError, OSError, ValueError) as problem:
            results = [f"The saves could not be compared: {problem!r}"], []
        failures += results[0]
        review += results[1]
    else:
        failures.append("Not all three saves exist, so none were compared")
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS opened containers and the player's items stayed exact across two saves and reopens. "
          "REVIEW lines, if any, are not judged")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
