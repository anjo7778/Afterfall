"""Strict gate: the fuel of a portable engine on disk must equal its last live value in every visit.

reopen_check.py compares a reopened engine with the save. That misses a save that was already out of date.
This gate is separate, so a stable building result and a fuel rollback are never mixed up.
Read-only. Exit 0 continuous, 1 rollback or loss, 2 incomplete evidence. Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path
import re

from reopen_check import PASSES, SCOPES, engines

VISITS = PASSES + 1  # The last visit adds explicit normal saves before it leaves.
STATE = re.compile(r"AF_ZCT_SAVE state pass=(\d+) when=(\w+) time=(\d+) pos=(-?\d+),(-?\d+),(-?\d+) "
                   r"burn=(\S+) unsaved=(true|false)")
FINAL = ("stopping", "unloading")  # Nothing ticks between these and the last save.
SAVES = (("paused_save", "pause menu save"), ("flushed_save", "save-all flush"))


def read(log):
    """Map visit and position to the log rows in order: moment, tick, BurnTime, changed mark."""
    rows = {}
    for number, when, time, x, y, z, burn, unsaved in STATE.findall(log):
        rows.setdefault((int(number), (int(x), int(y), int(z))), []).append(
            (when, int(time), None if burn == "absent" else float(burn), unsaved == "true"))
    return rows


def reason(seen, last, disk):
    """Say why the save is out of date, only as far as the log shows it."""
    written = [(time, burn) for when, time, burn, _ in seen if when == "written"]
    if written and written[-1] != disk:
        return f"the game's last write was {written[-1][1]} at {written[-1][0]}, which is not what the save holds"
    if last[3]:
        return "the chunk was marked as changed at the end but was not written"
    return "the chunk was not marked as changed at the end, so Minecraft had no reason to write it"


def check(log, saves, least):
    """Compare the last live value with the save, for each visit."""
    failures, review, rows = [], [], read(log)
    for number, save in enumerate(saves, 1):
        judged = 0
        for pos, disk in sorted(save.items()):
            seen = rows.get((number, pos), [])
            final = [row for row in seen if row[0] in FINAL]
            print(f"Visit {number}, engine {pos}: " + ", ".join(
                f"{when} {burn} at {time}{' changed' if unsaved else ''}" for when, time, burn, unsaved in seen)
                + f", disk {disk[1]} at {disk[0]}")
            if not final or final[-1][2] is None or disk[1] is None:
                review.append(f"Visit {number}: no final live value or no saved value for the engine at {pos}")
                continue
            judged += 1
            last = final[-1]
            if disk[1] != last[2]:
                failures.append(f"Visit {number}: engine at {pos} ended with BurnTime {last[2]} at {last[1]}, but the save "
                                f"holds {disk[1]} from {disk[0]}, {disk[1] - last[2]:+} after reopening. Cause: "
                                + reason(seen, last, disk))
        if judged < least:
            review.append(f"Visit {number}: {judged} engines judged, expected at least {least}")
    return failures, review


def normal_saves(log, positions):
    """Diagnosis only: did an explicit normal save in the last visit write the current value?"""
    review, rows = [], read(log)
    for pos in sorted(positions):
        seen = rows.get((VISITS, pos), [])
        moments = [row[0] for row in seen]
        if any(moments.count(moment) != 1 for moment in ("held", *(name for name, _ in SAVES))):
            review.append(f"Visit {VISITS}: no complete record of the normal saves for the engine at {pos}")
            continue
        start = moments.index("held")
        for moment, label in SAVES:
            end = moments.index(moment)
            wrote = [row for row in seen[start:end] if row[0] == "written"]
            marked = "marked" if seen[start][3] else "not marked"
            result = (f"wrote {wrote[-1][2]}, live value {seen[end][2]}" if wrote else
                      f"did not write the chunk, live value {seen[end][2]}")
            print(f"DIAGNOSIS {label}, engine {pos}: chunk {marked} as changed before it, {result}")
            start = end
    return review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of a full run, with logs and copies")
    root = parser.parse_args(argv).root
    path = root / "logs/latest.log"
    copies = [root / "copies" / str(number) for number in range(1, VISITS + 1)]
    if not path.is_file() or not all((copy / "level.dat").is_file() for copy in copies):
        print(f"INCOMPLETE The log or one of the {VISITS} saves is missing, so fuel continuity was not judged")
        return 2
    log = path.read_text(encoding="utf8", errors="replace")
    try:
        saves = [engines(copy, SCOPES["full"]["boxes"]) for copy in copies]
    except (KeyError, OSError, ValueError) as problem:
        print(f"INCOMPLETE The saves could not be read: {problem!r}")
        return 2
    failures, review = check(log, saves, SCOPES["full"]["engines"])
    review += normal_saves(log, saves[-1])
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS fuel continuity: every save holds the last live value")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
