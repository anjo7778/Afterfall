"""Compare a smart chute in the saves with what the client saw when "Invalid block entity" was thrown.

The log must be the captured console log. With --root it also reads the block and the block entity in every stopped save,
including the world that the crashed game left behind. ClientChuteWatch writes the AF_CLIENT_CHUTE lines.
This is a diagnosis, never a gate, and it excuses no crash.

Exit 0 a finding, 2 missing evidence. Reading saves requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path
import re

import save_check

CHUTE = "create:smart_chute"
VOID = "minecraft:void_air"
WORLD = "saves/zct-guns"  # The world of GunCityCheck.
FAULT = re.compile(r"Invalid block entity (\S+).*? state at BlockPos\{x=(-?\d+), y=(-?\d+), z=(-?\d+)\}, got Block\{([^}]+)\}")
ROW = re.compile(r"AF_CLIENT_CHUTE pass=(?P<visit>\d+) time=(?P<time>\d+) pos=(?P<pos>-?\d+,-?\d+,-?\d+) player=(?P<player>\S+) "
                 r"cached=(?P<cached>\w+) own=(?P<own>\S+) seen=(?P<seen>\S+) entity=(?P<entity>\S+)")
FRAMES = 12


def frames(log, end):
    """The code path of the exception. session_phase.py keeps three frames, which may not reach the caller."""
    found = []
    for line in log[end:].splitlines()[1:]:
        if not line.strip().startswith("at ") or len(found) == FRAMES:
            break
        found.append(line.strip()[:200])
    return found


def stored(world, pos):
    """Return chunk status, block state and block entity id at one position, or None without that chunk."""
    x, y, z = pos
    for key, raw in save_check.records(world / "region"):
        if key == (x // 16, z // 16):
            chunk = save_check.parse(raw)
            sections = save_check.decode(chunk)
            block = sections[y // 16](y % 16 * 256 + z % 16 * 16 + x % 16) if y // 16 in sections else "no section"
            entity = next((str(e["id"]) for e in chunk.get("block_entities", []) if save_check.position(e) == pos), "none")
            return str(chunk["Status"]), block, entity
    return None


def check_saves(root, places):
    """Print each saved chute. Return True if all are whole, False if one is not, None if nothing was read."""
    results = []
    for world in [*sorted((root / "copies").glob("*")), root / WORLD]:
        if not (world / "region").is_dir():
            continue
        for pos in places:
            data = stored(world, pos)
            print(f"SAVED {world.relative_to(root).as_posix()} {pos}: "
                  + (f"chunk {data[0]}, block {data[1]}, block entity {data[2]}" if data else "chunk not in this save"))
            if data:
                results.append(data[1].split("[")[0] == data[2] == CHUTE)
    return all(results) if results else None


def report(log, root=None):
    fault = FAULT.search(log)
    rows = [match for match in ROW.finditer(log) if fault is None or match.start() < fault.start()]
    away = [row for row in rows if row["cached"] != "same"]
    for row in rows[-20:]:
        print("CLIENT " + row[0])
    print(f"Client records {len(rows)}, with the chunk out of reach {len(away)}")
    review = []

    if fault:
        kind, *place, got = fault.groups()
        pos = tuple(map(int, place))
        print(f"FAULT {kind} at {pos}, the world returned {got}")
        for frame in frames(log, fault.end()):
            print("    " + frame)
        last = next((row for row in reversed(rows) if row["pos"] == ",".join(place)), None)
        if last is None:
            review.append("no client record of this chute before the fault")
        elif last["cached"] == "same":
            print("CLIENT CHUNK WAS AVAILABLE at the start of that tick. A chunk out of reach does not explain this fault")
        elif CHUTE in last["own"] and VOID in last["seen"]:
            print(f"CLIENT CHUNK OUT OF REACH since tick {last['time']}, player chunk then {last['player']}. The chunk object "
                  "still held the chute and ticked it, but the world returned void air there")
        else:
            review.append(f"the last client record does not fit: {last[0]}")
        places = [pos]
    else:
        print("No such fault in this log")
        if away:
            print("EXPOSED WITHOUT A CRASH: the client kept a chute whose chunk was out of reach")
        else:
            review.append("the client never kept a chute out of reach, so nothing was reproduced")
        places = sorted({tuple(map(int, row["pos"].split(","))) for row in rows})

    if root is not None and places:
        whole = check_saves(root, places)
        if whole is None:
            review.append("no save holds the chunk")
        elif whole:
            print("SAVED DATA IS WHOLE: block and block entity match in every save that holds the chunk")
        else:
            print("SAVED DATA DIFFERS: a save lacks the block or its block entity. The client is not the only suspect")
    elif root is None:
        review.append("no saves were given, so the saved data is unknown")
    for problem in review:
        print("INCOMPLETE", problem)
    print("DIAGNOSIS ONLY. A crash stays a failure")
    return 2 if review else 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Captured console log, not latest.log")
    parser.add_argument("--root", type=Path, help="Stopped game directory with copies and saves")
    args = parser.parse_args(argv)
    if not args.log.is_file():
        print(f"INCOMPLETE No log at {args.log}")
        return 2
    try:
        return report(args.log.read_text(encoding="utf8", errors="replace"), args.root)
    except (KeyError, OSError, ValueError) as problem:
        print(f"INCOMPLETE The saves could not be read: {problem!r}")
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
