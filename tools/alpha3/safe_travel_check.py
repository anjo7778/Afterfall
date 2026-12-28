"""Judge the travel of the gun visits: short moves only, and no chunk that the client kept but could no longer find.

Reads the captured console log. SafeTravel writes the AF_SAFE_TRAVEL lines and ClientChuteWatch the AF_CLIENT_CHUTE lines.
A pass says nothing about long teleports, which still crash. The strict gun check judges the visits themselves.
Exit 0 pass, 1 failure, 2 missing evidence.
"""
import argparse
from pathlib import Path
import re

import chute_fault_report
import reopen_check

MOVE = re.compile(r"AF_SAFE_TRAVEL (start|hop) pass=(\d+) time=\d+ from=(-?\d+),(-?\d+) to=(-?\d+),(-?\d+)")
ARRIVED = re.compile(r"AF_SAFE_TRAVEL arrived pass=(\d+) ")
LOST = re.compile(r"AF_SAFE_TRAVEL lost .*")
LEFT = re.compile(r"AF_SAFE_TRAVEL left_behind .*chutes=(\w+)")
STOPPED = re.compile(r"AF_SAFE_TRAVEL failed .*")
CHUTE = "1911,70,6925"  # The one that crashed in runs 52268603939 and 52273398339.
VISITS = range(1, reopen_check.PASSES + 1)


def check(log):
    failures, review = [], []
    moves = [(kind, int(visit), max(abs(int(c) - int(a)), abs(int(d) - int(b)))) for kind, visit, a, b, c, d in MOVE.findall(log)]
    arrived = [int(visit) for visit in ARRIVED.findall(log)]
    left = LEFT.findall(log)
    rows = list(chute_fault_report.ROW.finditer(log))
    starts = [move for move in moves if move[0] == "start"]
    for visit in VISITS:
        near = sum(row["visit"] == str(visit) and row["pos"] == CHUTE and row["cached"] == "same" for row in rows)
        print(f"Visit {visit}: {sum(kind == 'hop' and number == visit for kind, number, _ in moves)} short moves, "
              f"{arrived.count(visit)} arrivals, chute {CHUTE} seen within reach {near} times")
        if visit not in arrived:
            review.append(f"visit {visit} reached no container")
        if not near:
            review.append(f"visit {visit} never loaded the chute at {CHUTE}, so its case was not tried")
    print(f"First way from the world spawn: {[size for _, _, size in starts]} chunks, {len(left)} spawn chunks left behind")

    if long := [move for move in moves if move[0] == "hop" and move[2] != 1]:
        failures.append(f"{len(long)} moves of more than one chunk")
    if len(starts) > 1 or any(visit != 1 for _, visit, _ in starts):
        failures.append("a long move other than the first one")
    if "true" in left:
        failures.append("a chute was left behind near the world spawn")
    if lost := LOST.findall(log):
        failures.append(f"{len(lost)} chunks out of reach on the client, first: {lost[0]}")
    if away := [row for row in rows if row["cached"] != "same"]:
        failures.append(f"{len(away)} chute records out of reach, first: {away[0][0]}")
    if stopped := STOPPED.search(log):
        failures.append(stopped[0])
    if chute_fault_report.FAULT.search(log):
        failures.append("the client crashed on a block entity, see the smart chute report")
    if not any(kind == "hop" for kind, _, _ in moves):
        review.append("no short move was recorded")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Captured console log, not latest.log")
    path = parser.parse_args(argv).log
    if not path.is_file():
        print(f"INCOMPLETE No log at {path}")
        return 2
    failures, review = check(path.read_text(encoding="utf8", errors="replace"))
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures or review:
        return 1 if failures else 2
    print("PASS all chunk transitions were followed by the client. Long teleports stay unsafe")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
