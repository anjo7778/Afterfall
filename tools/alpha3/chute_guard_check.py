"""Stage Create for the chute guard trial, and judge its two runs. Starts no game.

stage NEW_FOLDER                         Download Create 6.0.10 from its pinned link and verify its hash.
judge OFF_LOG OFF_EXIT ON_LOG ON_EXIT    The run without the guard must crash as in run 52273398339. The one with it must not.

The crash without the guard is the proof that the test meets the fault. It is shown, never counted as a working game.
Exit 0 pass, 1 failure, 2 the fault was not met or evidence is missing.
"""
import argparse
import hashlib
from pathlib import Path
import re
from urllib.request import Request, urlopen

import chute_fault_report
import vehicle_profile

CREATE = "create-1.21.1-6.0.10.jar"
LATER = 20  # Client ticks between the lines "first" and "later".
PLACED = re.compile(r"AF_CHUTE_JUMP placed pos=(\S+)")
FIRST = re.compile(r"AF_CHUTE_JUMP first attempt=(\d+) reach=(\w+) chute=(\w+)")
AFTER = re.compile(r"AF_CHUTE_JUMP later attempt=(\d+) reach=(\w+) chute=(\w+) table_ticks=(-?\d+)")
DROPPED = re.compile(r"AF_CHUTE_GUARD dropped pos=(\S+)")
RETURNED = "AF_CHUTE_JUMP returned reach=true block=create:smart_chute chute=create:smart_chute table=true"


def stage(root):
    request = Request(vehicle_profile.CURSEFORGE[CREATE], headers={"User-Agent": "mod-trial-check"})
    with urlopen(request, timeout=60) as response:
        data = response.read()
    if hashlib.sha256(data).hexdigest() != vehicle_profile.BASE[CREATE]:
        raise ValueError(f"Unexpected JAR: {CREATE}")
    (root / "mods").mkdir(parents=True)
    (root / "mods" / CREATE).write_bytes(data)
    print("Verified", CREATE)


def fresh_out_of_reach(log):
    """Attempts in which the new chute's first tick came when its chunk could no longer be found."""
    return [attempt for attempt, reach, chute in FIRST.findall(log) if (reach, chute) == ("false", "true")]


def judge_off(log, code):
    fault, place = chute_fault_report.FAULT.search(log), PLACED.search(log)
    if DROPPED.search(log):
        return ["the guard was active in the run without it"], []
    if fault is None:
        if code:
            return [f"the run without the guard ended with {code}, but not with the known fault"], []
        return [], [f"the known fault did not occur, {len(fresh_out_of_reach(log))} attempts were out of reach"]
    print(f"EXPECTED CRASH without the guard: {fault[0]}")
    failures = [] if code else ["the fault was logged, but the client did not stop"]
    if (place is None or place[1] != ",".join(fault.group(2, 3, 4)) or fault[1] != chute_fault_report.CHUTE
            or fault[5] != chute_fault_report.VOID):
        failures.append("the crash is another one than the known fault at the placed chute")
    if not fresh_out_of_reach(log[:fault.start()]):
        failures.append("the crash came without a new chute out of reach")
    return failures, []


def judge_on(log, code):
    failures, review = [], []
    away, place = fresh_out_of_reach(log), PLACED.search(log)
    dropped = DROPPED.findall(log)
    later = {row[0]: row[1:] for row in AFTER.findall(log)}
    print(f"With the guard: {len(away)} attempts out of reach, {len(dropped)} client chutes dropped")
    if code or chute_fault_report.FAULT.search(log):
        failures.append(f"the client failed with the guard, exit {code}")
    if place and set(dropped) - {place[1]}:
        failures.append("the guard dropped something other than the placed chute")
    if not away:
        review.append("no new chute was out of reach with the guard, so it was not tried")
    for attempt in away:
        if attempt not in later:
            review.append(f"attempt {attempt} has no later record")
            continue
        reach, chute, ticks = later[attempt]
        if (reach, chute) != ("false", "false"):
            failures.append(f"attempt {attempt}: the chute was not dropped, or its chunk came back")
        if int(ticks) != LATER:
            failures.append(f"attempt {attempt}: the other block entity ticked {ticks} times instead of {LATER}")
    if not code:
        for text, problem in ((RETURNED, "chunk, chute or table not complete after the return"),
                              ("AF_CHUTE_JUMP server same=true", "the server's chute changed or was not compared"),
                              ("AF_CHUTE_JUMP DONE", "the run did not finish")):
            if text not in log:
                failures.append(problem)
    return failures, review


def judge(off, off_exit, on, on_exit):
    results = [judge_off(off, off_exit), judge_on(on, on_exit)]
    failures, review = ([problem for result in results for problem in result[i]] for i in (0, 1))
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures or review:
        return 1 if failures else 2
    print("PASS the guard stopped the known fault and nothing else changed. Create alone, no ZCT, vehicles or guns")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("stage").add_argument("root", type=Path)
    both = commands.add_parser("judge")
    for name, kind in (("off", Path), ("off_exit", int), ("on", Path), ("on_exit", int)):
        both.add_argument(name, type=kind)
    args = parser.parse_args(argv)
    if args.command == "stage":
        stage(args.root)
        return 0
    if not args.off.is_file() or not args.on.is_file():
        print("INCOMPLETE A log is missing")
        return 2
    off, on = (path.read_text(encoding="utf8", errors="replace") for path in (args.off, args.on))
    return judge(off, args.off_exit, on, args.on_exit)


if __name__ == "__main__":
    raise SystemExit(main())
