"""Count mod-loading failures across stopped startup-only server launches. Reads logs only.

Each launch uses a fresh directory and an empty world name. NeoForge 21.1.235 then loads every
mod, logs the END line below and returns before it creates or opens a world.
"""
import argparse
from collections import Counter
import json
from math import comb
from pathlib import Path

from arrival_report import check_errors
from visit_watch import ERROR, REGISTRATION

END = "Invalid world directory specified, must not be null, empty or the same directory as your universe!"
MODS = (" (railways)", " (createbigcannons)", " (ritchiesprojectilelib)",
        "1.3.2 (simulated)", "1.3.2 (aeronautics)", "2.0.7 (sable)")


def classify(log):
    """Return clean, registration or review, with a reason. The END line is the only allowed error."""
    lines = [line for line in log.splitlines() if END not in line]
    try:
        check_errors("server", "\n".join(lines))
    except ValueError as problem:
        # Same rule as visit_watch, so a log that ends before the rollback line still counts as a failure.
        failed = any(ERROR.search(line) and any(marker in line for marker in REGISTRATION) for line in lines)
        return ("registration" if failed else "review"), str(problem)
    if log.count(END) != 1:
        return "review", "Mod loading did not reach the expected end"
    missing = [mod for mod in MODS if mod not in log]
    if missing:
        return "review", f"Missing mods {missing}"
    return "clean", "All mods loaded"


def upper_bound(failures, launches):
    """One-sided 95% upper bound on the failure rate."""
    if not 0 <= failures <= launches or not launches:
        raise ValueError("Need at least one counted launch")
    if failures == launches:
        return 1.0
    low, high = 0.0, 1.0
    for _ in range(60):
        rate = (low + high) / 2
        tail = sum(comb(launches, k) * rate**k * (1 - rate)**(launches - k) for k in range(failures + 1))
        low, high = (rate, high) if tail > 0.05 else (low, rate)
    return high


def outcome(root):
    """Combine the log with the record from startup_probe.py. Anything incomplete needs review."""
    log, record = root / "logs/latest.log", root / "probe.json"
    if not log.is_file() or not record.is_file():
        return "review", "Missing log or probe record"
    result, reason = classify(log.read_text(encoding="utf8", errors="replace"))
    probe = json.loads(record.read_text(encoding="utf8"))
    if (root / "world").exists() or any(root.rglob("level.dat")):
        return "review", "Unexpected world"
    if result == "clean" and (probe["timed_out"] or probe["exit"] != 0):
        return "review", f"Mods loaded, but the process did not end cleanly {probe}"
    return result, reason


def main(roots):
    if len({root.resolve() for root in roots}) != len(roots):
        raise ValueError("Each launch needs its own directory")
    counts = Counter()
    for root in roots:
        result, reason = outcome(root)
        counts[result] += 1
        print(f"{result:12} {root}  {reason}")
    counted = counts["clean"] + counts["registration"]
    print(f"Registration failures {counts['registration']} of {counted}. Launches needing review {counts['review']}")
    if counted:
        print(f"95% upper bound on the failure rate {100 * upper_bound(counts['registration'], counted):.1f}%")
    return int(counts["registration"] > 0 or counts["review"] > 0)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("launch", type=Path, nargs="+", help="Every launch directory, including failed ones")
    raise SystemExit(main(parser.parse_args().launch))
