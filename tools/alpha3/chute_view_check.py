"""Judge the two runs of ChuteViewCheck.java, where a lower render distance leaves a new chute's chunk out of reach.

The rules for the crash without the guard, and for the guard itself, are those of chute_guard_check.py, unchanged. This
judge adds the cause: before each chute out of reach the game itself must have lowered the distance from 8 to 2, and the
player must not have moved. So a crash or a pass cannot come from a teleport.

Starts no game. Exit 0 pass, 1 failure, 2 the fault was not met or evidence is missing.
"""
import argparse
from pathlib import Path
import re

import chute_fault_report
import chute_guard_check as guard

HIGH, LOW = 8, 2
LOWERING = re.compile(r"AF_CHUTE_VIEW lowering attempt=(\d+) view=(\d+) requested=(\d+) moved=(\w+)")
# The first is written by the check, the second by Minecraft when it applies the new distance.
STEP = re.compile(LOWERING.pattern + rf"|(Changing view distance to {LOW}, from {HIGH})")
FIRST = re.compile(r"AF_CHUTE_VIEW first attempt=(\d+) reach=false chute=true")


def check_cause(log, wanted=None):
    """Every new chute out of reach needs its own lowering. With a number, exactly that many lowerings must exist."""
    failures, review = [], []
    if "AF_CHUTE_JUMP" in log or "AF_LONG_TRAVEL" in log:
        failures.append("a teleport check was active as well")
    lowered, open_attempt = {}, None  # Attempt to the place in the log where Minecraft applied it.
    for step in STEP.finditer(log):
        if step[5]:
            if open_attempt is not None:
                lowered[open_attempt] = step.end()
            open_attempt = None
            continue
        open_attempt = int(step[1])
        if step[4] != "false":
            failures.append(f"attempt {open_attempt}: the player moved to another chunk")
        if (int(step[2]), int(step[3])) != (HIGH, HIGH):
            review.append(f"attempt {open_attempt}: the distance was {step[2]}, requested {step[3]}, not {HIGH}")
    for first in FIRST.finditer(log):
        if lowered.get(int(first[1]), first.start() + 1) > first.start():
            review.append(f"attempt {first[1]}: a chute was out of reach without a lowered distance before it")
    if wanted is not None and list(lowered) != list(range(1, wanted + 1)):
        review.append(f"expected {wanted} lowered distances, found {list(lowered)}")
    print("Render distance lowered in attempts", list(lowered))
    return failures, review


def judge(off, off_exit, on, on_exit):
    fault = chute_fault_report.FAULT.search(off)
    results = []
    for label, log, code, rules, cause in (
            ("without the guard", off, off_exit, guard.judge_off, (off[:fault.start()] if fault else off, None)),
            ("with the guard", on, on_exit, guard.judge_on, (on, guard.ATTEMPTS))):
        print(f"--- Run {label}")
        # Both checks write the same records under their own name.
        for result in (rules(log.replace("AF_CHUTE_VIEW", "AF_CHUTE_JUMP"), code), check_cause(*cause)):
            results.append([[f"{label}: {problem}" for problem in part] for part in result])
    failures, review = ([problem for result in results for problem in result[i]] for i in (0, 1))
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures or review:
        return 1 if failures else 2
    print("PASS a lower render distance caused the known fault, and the guard stopped it. Create alone. "
          "The guard stays test code")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for name, kind in (("off", Path), ("off_exit", int), ("on", Path), ("on_exit", int)):
        parser.add_argument(name, type=kind)
    args = parser.parse_args(argv)
    if not args.off.is_file() or not args.on.is_file():
        print("INCOMPLETE A log is missing")
        return 2
    off, on = (path.read_text(encoding="utf8", errors="replace") for path in (args.off, args.on))
    return judge(off, args.off_exit, on, args.on_exit)


if __name__ == "__main__":
    raise SystemExit(main())
