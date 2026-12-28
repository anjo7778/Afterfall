"""Judge Afterfall's own data in a ZCT world across two reopens, made by CityStateCheck.java.

Containers, items, inventory, buildings and glue are judged by loot_persist_check.py with its rules unchanged.
This file adds the infection and suppression timers, the bulletin marker, the district ledger, bandages stored in a
ZCT container, and the loot that the vehicle base rolls for each category.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import loot_persist_check
import save_check
from reopen_check import PASSES, SCOPES, check_log

ACTIVE = "afterfall:infection_seconds_v1"
RESERVE = "afterfall:suppression_seconds_v1"
MARKER = "afterfall:last_broadcast_day_v1"
ONSET, DOSE = 3600, 1800
BANDAGES, DOSES = 3, 1  # Two bandages supplied and one from the hospital call. One of two doses was used.
# One use of aid and one hospital call in the district of the vehicle base, on the first day.
LEDGER = {"Version": 1, "Day": 1, "Districts": [
    {"X": 3, "Z": 13, "Losses": 0, "Used": 1, "DispatchV1": {"police": 0, "hospital": 1, "military": 0}}]}
BULLETIN = "[Emergency Radio"


def disk_state(world):
    """The same data as recordState in the fixture, read from a stopped save."""
    import nbtlib

    data = nbtlib.load(world / "level.dat")["Data"]
    return {"Time": data["Time"], "Player": data["Player"].get("NeoForgeData", {}),
            "Ledger": nbtlib.load(world / "data/afterfall_outbreak.dat")["data"]}


def states(root):
    """Every record in order, as visit, moment and data."""
    import nbtlib

    for number in range(1, PASSES + 1):
        for moment in ("given" if number == 1 else "loaded", "left"):
            yield number, moment, nbtlib.load(root / "state" / f"{number}-{moment}.nbt")
        yield number, "saved", disk_state(root / "copies" / str(number))


def check_state(rows):
    """The disease clock stands still while a dose works. The dose itself runs only while the player is in the world."""
    failures, before = [], None
    for number, moment, data in rows:
        label, player, time = f"Visit {number}, {moment}", data["Player"], int(data["Time"])
        active, reserve = (int(player.get(key, 0)) for key in (ACTIVE, RESERVE))
        day = int(player.get("PlayerPersisted", {}).get(MARKER, 0))
        print(f"{label}: time {time}, infection {active}, suppression {reserve}, last bulletin day {day}")
        if active != ONSET:
            failures.append(f"{label}: infection has {active} seconds left, expected {ONSET}")
        if moment != "given" and day != 1:
            failures.append(f"{label}: last bulletin day is {day}, expected 1")
        if save_check.plain(data["Ledger"]) != save_check.plain(LEDGER):
            failures.append(f"{label}: unexpected district ledger {data['Ledger']}")
        if before is None:
            if reserve != DOSE:
                failures.append(f"{label}: suppression has {reserve} seconds left, expected {DOSE}")
        else:
            seconds, drop = (time - before[0]) // 20, before[1] - reserve
            # The world ticks for a moment before the player has joined, so loading may cost one second at most.
            if not 0 <= drop <= (1 if moment == "loaded" else seconds + 1):
                failures.append(f"{label}: suppression went from {before[1]} to {reserve} in {seconds} seconds")
            elif moment == "left" and drop < seconds - 1:
                failures.append(f"{label}: suppression only fell by {drop} in {seconds} seconds")
        before = time, reserve
    return failures


def check_items(root, kinds):
    """Afterfall's items are where the first visit put them, and each loot category rolled something."""
    failures, review = [], []
    fresh, opened = (loot_persist_check.live(root, "1-" + moment)[0] for moment in ("fresh", "opened"))
    left, inventory = loot_persist_check.live(root, "1-left")
    rolled = {kind: Counter() for kind in kinds}
    for pos, entity in opened.items():
        table = pos in fresh and save_check.loot(fresh[pos])
        if table:
            for (_, name, _), count in save_check.payloads(entity).items():
                rolled.setdefault(table[0].rsplit("/", 1)[-1], Counter())[name] += count
    for kind, items in rolled.items():
        print(f"Rolled loot, {kind}: {dict(sorted(items.items()))}")
        if not items:
            review.append(f"No opened {kind} container held any item, so that category was not tested")
        # Afterfall's loot modifier lists only vanilla tables.
        if any(name.startswith("afterfall:") for name in items):
            failures.append(f"Afterfall items appeared in rolled {kind} loot: {dict(items)}")
    stored, carried = Counter(), Counter()
    for target, source in ((stored, loot_persist_check.units({pos: left[pos] for pos in opened.keys() & left.keys()})),
                           (carried, loot_persist_check.units({}, inventory or []))):
        for (_, name, _), count in source.items():
            target[name] += count
    found = stored["afterfall:bandage"], carried["afterfall:suppressant"]
    print("Bandages stored in ZCT containers", found[0], " doses carried", found[1])
    if found != (BANDAGES, DOSES):
        failures.append(f"Expected {BANDAGES} stored bandages and {DOSES} carried dose, found {found[0]} and {found[1]}")
    return failures, review


def check_random_ticks(root):
    """The fixture turns random ticks off, so that grass does not grow or die. Blocks are still compared strictly."""
    import nbtlib

    failures = []
    for number in range(1, PASSES + 1):
        speed = nbtlib.load(root / "copies" / str(number) / "level.dat")["Data"].get("GameRules", {}).get("randomTickSpeed")
        print(f"Random tick speed in copy {number}: {speed}")
        if speed != "0":
            failures.append(f"Copy {number}: random tick speed is {speed}, expected 0")
    return failures, []


def check_bulletin(log):
    count = sum("[CHAT]" in line and BULLETIN in line for line in log.splitlines())
    print("Daily bulletins shown", count)
    if count > 1:
        return [f"The bulletin of day 1 was shown {count} times"], []
    return [], [] if count else ["No bulletin in the client log, so a repeated one could not be noticed"]


def judge(root, code):
    path = root / "logs/latest.log"
    log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
    failures, review = check_log(log, code)
    if not all((root / "copies" / str(number) / "level.dat").is_file() for number in range(1, PASSES + 1)):
        return failures + ["Not all three saves exist, so none were compared"], review
    scope = SCOPES["full"]
    try:
        results = [check_random_ticks(root), check_bulletin(log), check_items(root, scope["loot"]), (check_state(states(root)), []),
                   loot_persist_check.check(root, scope["loot"], scope["boxes"])]
    except (KeyError, OSError, ValueError) as problem:
        results = [([f"The data could not be compared: {problem!r}"], [])]
    for result in results:
        failures += result[0]
        review += result[1]
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, live, state and copies")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    failures, review = judge(args.root, args.exit)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS Afterfall's state and items and the ZCT vehicle base stayed intact across two saves and reopens. "
          "REVIEW lines, if any, are not judged")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
