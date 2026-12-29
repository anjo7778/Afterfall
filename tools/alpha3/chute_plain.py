"""Repeat the accepted chute guard trial with Create's plain chute. The guard names it, but every trial so far used a smart chute.

prepare                                  Copy the frozen ChuteJumpCheck.java with the plain chute as the placed block.
judge OFF_LOG OFF_EXIT ON_LOG ON_EXIT    The unchanged rules of chute_guard_check.py, with the plain chute as the expected one.

Starts no game. Exit 0 pass, 1 failure, 2 evidence is missing, or the plain chute did not crash without the guard.
"""
import argparse
from pathlib import Path

import candidate_jar
import chute_fault_report
import chute_guard_check

SMART, PLAIN = "create:smart_chute", "create:chute"
FROZEN = "src/chutejump/java"
DERIVED = "build/alpha3-chute-plain-fixture/java"
NAME = "dev/afterfall/ChuteJumpCheck.java"
PLACED = 'ResourceLocation.parse("{}")'


def derive(source):
    if source.count(PLACED.format(SMART)) != 1:
        raise ValueError("The frozen fixture no longer places exactly one smart chute")
    return source.replace(PLACED.format(SMART), PLACED.format(PLAIN))


def judge(off, off_exit, on, on_exit):
    """Only the expected block changes, and only during this call."""
    saved = chute_fault_report.CHUTE, chute_guard_check.RETURNED
    try:
        chute_fault_report.CHUTE = PLAIN
        chute_guard_check.RETURNED = saved[1].replace(SMART, PLAIN)
        print("Expected chute:", PLAIN)
        return chute_guard_check.judge(off, off_exit, on, on_exit)
    finally:
        chute_fault_report.CHUTE, chute_guard_check.RETURNED = saved


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    both = commands.add_parser("judge")
    for name, kind in (("off", Path), ("off_exit", int), ("on", Path), ("on_exit", int)):
        both.add_argument(name, type=kind)
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((candidate_jar.REPO / FROZEN / NAME).read_text(encoding="utf8"))
        target = candidate_jar.REPO / DERIVED / NAME
        target.parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        target.write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}/{NAME}, one block replaced")
        return 0
    if not args.off.is_file() or not args.on.is_file():
        print("INCOMPLETE A log is missing")
        return 2
    off, on = (path.read_text(encoding="utf8", errors="replace") for path in (args.off, args.on))
    return judge(off, args.off_exit, on, args.on_exit)


if __name__ == "__main__":
    raise SystemExit(main())
