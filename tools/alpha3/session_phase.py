"""Place each serious log line of a hosted reopen run in its visit and phase: opening, open, closing or copied.

Reads the captured console log, for example build/alpha3-gun.log. latest.log lacks the crash report, which only goes to
the console. It explains when something happened, not why, and is never a gate.

Exit 0 the first fault was placed, or all visits completed. Exit 2 the log ends early without a known fault.
"""
import argparse
from pathlib import Path
import re

STAMP = re.compile(r"^\[(?P<time>[^\]]*\d\d:\d\d:\d\d[^\]]*)\] \[(?P<thread>.+?)/(?P<level>[A-Z]+)\]")
READY = re.compile(r"AF_ZCT_SAVE ready pass=(\d+)")
COPIED = re.compile(r"AF_ZCT_SAVE copied pass=(\d+)")
EXIT = re.compile(r"non-zero exit value (-?\d+)")
# Texts from the Minecraft 1.21.1 and NeoForge 21.1.235 source. The first fault decides the phase of the crash.
FAULTS = {
    "Encountered an unexpected exception": "server thread",
    "Unreported exception thrown!": "client thread",
    "Reported exception thrown!": "client thread",
}
REPORT = "Description: "  # In the crash report. Alone it means that no thread logged the fault before.
HIDDEN = ("Exception stopping the server", "Exception closing the level", "Failed to unlock level")
OTHER = ("Exception caught in connection", "Uncaught exception in server thread", "Client disconnected with reason",
         "Failed to read level", "Failed to load level data or datapacks", "Error executing task on",
         "Shutdown failure!")
FRAMES = 3


def trace(lines):
    """Keep the exception, each cause and the first frames of both. Stop at the next log line or a blank one."""
    kept, frames = [], 0
    for line in lines:
        text = line.strip()
        if STAMP.match(line) or not text and kept:
            break
        if not text:
            continue
        frames = frames + 1 if text.startswith(("at ", "...")) else 0
        if frames <= FRAMES:
            kept.append(text[:300])
    return kept[:20]


def events(log):
    """Return all placed events, the last visit and whether every visit completed."""
    lines, found = log.splitlines(), []
    visit, phase, done, reported = 1, "opening", False, False
    for number, line in enumerate(lines):
        stamp = STAMP.match(line)
        if stamp is None:
            # The report of a server fault is printed too, and repeats what the server thread has logged.
            if line.startswith(REPORT) and not reported:
                reported = True
                found.append((visit, phase, "report", "console", "", line.strip(), trace(lines[number + 1:number + 400])))
            continue
        if match := READY.search(line):
            visit, phase = int(match[1]), "open"
        elif "Stopping singleplayer server as player logged out" in line:
            phase = "closing"
        elif match := COPIED.search(line):
            visit, phase = int(match[1]) + 1, "opening"
        elif "AF_ZCT_SAVE DONE" in line:
            visit, phase, done = visit - 1, "copied", True
        kind = next((name for texts, name in ((FAULTS, "fault"), (HIDDEN, "hidden"), (OTHER, "other"))
                     if any(text in line for text in texts)), None)
        if kind is None and stamp["thread"].startswith("Netty") and stamp["level"] in ("ERROR", "FATAL"):
            kind = "other"
        if kind:
            found.append((visit, phase, kind, stamp["thread"], stamp["time"], line[stamp.end():].strip()[:300],
                          trace(lines[number + 1:number + 400])))
    return found, visit, phase, done


def report(log):
    found, visit, phase, done = events(log)
    for where, when, kind, thread, time, text, details in found:
        print(f"{kind.upper()} visit {where}, {when}, {thread} {time}: {text}")
        for detail in details:
            print("    " + detail)
    if any(event[2] == "hidden" for event in found):
        print("HIDDEN: the server failed while stopping. The game goes on after that, so the save may be incomplete")
    if match := EXIT.search(log):
        print(f"Game process exit {match[1]}")
    first = next((event for event in found if event[2] in ("fault", "report")), None)
    if first:
        side = next((side for text, side in FAULTS.items() if text in first[5]), "thread not logged")
        print(f"FIRST FAULT in visit {first[0]}, {first[1]}, {side}")
        return 0
    if done:
        print(f"No crash. All visits completed, the last was {visit}")
        return 0
    print(f"NO CAUSE IN THIS LOG. It ends in visit {visit}, {phase}")
    return 2


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Captured console log of a hosted run, not latest.log")
    path = parser.parse_args(argv).log
    if not path.is_file():
        print(f"INCOMPLETE No log at {path}")
        return 2
    return report(path.read_text(encoding="utf8", errors="replace"))


if __name__ == "__main__":
    raise SystemExit(main())
