"""Check that the opt-in engine fuel fix acted, and only on chunks that hold a portable engine.

This does not judge the fuel. fuel_continuity.py stays the only gate for that and does not know about the fix.
Read-only. Exit 0 as intended, 1 acted outside its scope or without a write, 2 no proof that it acted.
"""
import argparse
from pathlib import Path
import re

from fuel_continuity import STATE, VISITS

ACTIVE = "AF_ENGINE_SAVE active engine=true"
MARKED = re.compile(r"AF_ENGINE_SAVE marked dimension=(\S+) chunk=(-?\d+),(-?\d+) engines=\d+")
COPIED = re.compile(r"AF_ZCT_SAVE copied pass=(\d+)")


def check(log, visits=VISITS):
    failures, review = [], []
    lines = iter(log.splitlines())
    for number in range(1, visits + 1):
        active, marks, waiting, holds_engine = 0, [], set(), set()
        for line in lines:
            active += ACTIVE in line
            if mark := MARKED.search(line):
                chunk = mark[1], int(mark[2]), int(mark[3])
                marks.append(chunk)
                waiting.add(chunk)
            elif state := STATE.search(line):
                chunk = "minecraft:overworld", int(state[4]) // 16, int(state[6]) // 16
                if state[2] == "unloading":
                    holds_engine.add(chunk)
                elif state[2] == "written":
                    waiting.discard(chunk)
            elif COPIED.search(line):
                break
        print(f"Visit {number}: fix active {active}, chunks marked {len(marks)} {marks[:5]}, "
              f"engine chunks unloaded {len(holds_engine)}")
        if active != 1:
            review.append(f"Visit {number}: the fix reported itself active {active} times, expected once")
        if set(marks) - holds_engine:
            failures.append(f"Visit {number}: marked chunks without a known engine {sorted(set(marks) - holds_engine)}")
        if len(marks) != len(set(marks)):
            failures.append(f"Visit {number}: a chunk was marked more than once")
        if waiting:
            failures.append(f"Visit {number}: marked but not written afterwards {sorted(waiting)}")
        # Without the fix, run 52215664640 rolled back in every visit after the first.
        if number > 1 and not marks:
            review.append(f"Visit {number}: no chunk was marked, so a continuity pass would not be due to the fix")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of a full-fix run")
    path = parser.parse_args(argv).root / "logs/latest.log"
    if not path.is_file():
        print("INCOMPLETE No client log")
        return 2
    failures, review = check(path.read_text(encoding="utf8", errors="replace"))
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS the fix acted only on unloading chunks with a portable engine, and each was written")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
