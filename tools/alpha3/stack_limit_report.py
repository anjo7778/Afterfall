"""Report the real stack limit of LesRaisins items before the first save and after a reopen, from StackLimitWatch's log.

effective  the limit the game uses, from the item's own code
component  max_stack_size as the stack sees it, own = stored on this stack, default = from the item type
copy       the effective limit of a copy, reloaded = of the same stack written and read back in memory
same       whether the game would still treat the stack and its reloaded form as the same item, so that they can stack

This is an observation, never a gate. gun_city_check.py keeps failing on the changed component.
Exit 0 a blood pack was seen fresh and after a reopen, 2 not observed. Needs no other package.
"""
import argparse
from pathlib import Path
import re

BLOOD_PACK = "lrtactical:blood_pack"
ROW = re.compile(r"AF_STACK_LIMIT pass=(?P<visit>\d+) when=(?P<when>\w+) pos=(?P<pos>\S+) slot=(?P<slot>\d+) "
                 r"item=(?P<item>\S+) count=(?P<count>\d+) effective=(?P<effective>\d+) component=(?P<component>\S+) "
                 r"own=(?P<own>\S+) default=(?P<default>\d+) copy=(?P<copy>\d+) reloaded=(?P<reloaded>\d+) "
                 r"same=(?P<same>true|false) data=(?P<data>.*)")


def read(log):
    """Map each container slot to its rows in order. A container without a known position cannot be followed."""
    found = {}
    for match in ROW.finditer(log):
        row = match.groupdict()
        if row["pos"] != "unknown":
            found.setdefault((row["pos"], int(row["slot"])), []).append(row)
    return found


def compare(fresh, later):
    """Say what the reopen did to one stack, from its first opening and its first opening after a reopen."""
    lines = []
    if fresh["effective"] == later["effective"]:
        lines.append(f"LIMIT SAME: {fresh['effective']} before the save and after the reopen")
    else:
        lines.append(f"LIMIT CHANGED: {fresh['effective']} before the save, {later['effective']} after the reopen")
    if fresh["own"] != later["own"]:
        lines.append(f"Stored component changed from {fresh['own']} to {later['own']}")
    if fresh["reloaded"] != later["effective"]:
        lines.append(f"NOT REPRODUCED IN MEMORY: a reload in memory gave {fresh['reloaded']}")
    if fresh["same"] == "false":
        lines.append("SPLIT: the fresh stack and its reloaded form do not count as the same item, so they cannot stack")
    for label, row in (("fresh", fresh), ("reopened", later)):
        if int(row["count"]) > int(row["effective"]):
            lines.append(f"OVER LIMIT: {row['count']} items in the {label} stack")
    return lines


def report(log):
    """Print every followed stack and return how many blood packs were seen fresh and after a reopen."""
    packs = 0
    for (pos, slot), rows in sorted(read(log).items()):
        fresh = next((row for row in rows if row["visit"] == "1" and row["when"] == "opened"), None)
        later = next((row for row in rows if row["visit"] != "1" and row["when"] == "opened"), None)
        blood = any(BLOOD_PACK in row["data"] for row in rows)
        print(f"{'BLOOD PACK' if blood else 'Other item'} {rows[0]['item']} at {pos}, slot {slot}")
        for row in rows:
            print(f"  visit {row['visit']} {row['when']}: " + ", ".join(f"{name} {row[name]}" for name in (
                "count", "effective", "component", "own", "default", "copy", "reloaded", "same")))
        print(f"  data {rows[0]['data'][:500]}")
        if fresh is None or later is None or fresh["item"] != later["item"]:
            print("  Not seen both fresh and after a reopen")
            continue
        packs += BLOOD_PACK in fresh["data"] and BLOOD_PACK in later["data"]
        for line in compare(fresh, later):
            print("  " + line)
    return packs


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Client log of the observation run")
    path = parser.parse_args(argv).log
    packs = report(path.read_text(encoding="utf8", errors="replace")) if path.is_file() else 0
    print("OBSERVATION ONLY. It does not change the result of the gun check")
    if not packs:
        print("INCOMPLETE No blood pack was seen both fresh and after a reopen")
        return 2
    print(f"Blood packs observed before the save and after a reopen: {packs}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
