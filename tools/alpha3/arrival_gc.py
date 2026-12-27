"""Show how much of each slow client frame was a garbage collection pause, from preserved text logs.

Diagnostic only, it never accepts or rejects a run. Starts no JVM, unlike ArrivalSamples, which stays the
fuller check. Reads perf-gc.log and latest.log. Times are matched through the game log's clock, so expect
an error of a few milliseconds. Other JVM or system pauses are not visible here.
"""
import argparse
from datetime import datetime
from pathlib import Path
import re

from arrival_pair import stamp

# Written by -Xlog:gc:file=perf-gc.log:time,uptime when a pause ends.
PAUSE = re.compile(r"^\[(\d{4}-\d\d-\d\dT[\d:.]+[+-]\d{4})\].*?GC\(\d+\) (Pause .*?) (\d+(?:\.\d+)?)ms\s*$", re.M)


def pauses(text):
    """Return (begin, end, name) in epoch seconds."""
    found = []
    for time, name, length in PAUSE.findall(text):
        end = datetime.fromisoformat(time).timestamp()
        found.append((end - float(length) / 1000, end, name))
    if not found:
        raise ValueError("No timed pauses in the garbage collection log")
    return found


def overlap(found, begin, end):
    """Return the paused milliseconds between two times."""
    return 1000 * sum(max(0.0, min(end, b) - max(begin, a)) for a, b, _ in found)


def slow_frames(log, found, count=5):
    """Return every frame over 50 ms, and at least the slowest few, with pause time in total and before rendering."""
    origin, result = stamp(log, "ARRIVAL start"), []
    for line in log.splitlines():
        if "DETAIL frame=" not in line:
            continue
        row = {key: int(value) for key, value in re.findall(r"(\w+)=(-?\d+)", line)}
        begin = origin + row["startUs"] / 1e6
        before = max(0, row["pre"])
        result.append({"frame": row["frame"], "ms": row["gapUs"] / 1000, "before": before / 1000,
                       "cpu": row["cpuUs"] / 1000 if row["cpuUs"] >= 0 else None,
                       "gc": overlap(found, begin, begin + row["gapUs"] / 1e6),
                       "gc_before": overlap(found, begin, begin + before / 1e6)})
    if not result:
        raise ValueError("No detailed frame trace")
    result.sort(key=lambda row: -row["ms"])
    return [row for place, row in enumerate(result) if place < count or row["ms"] > 50]


def report(server):
    client = server.with_name(server.name + "Client")
    log = (client / "logs/latest.log").read_text(encoding="utf8")
    found = pauses((client / "perf-gc.log").read_text(encoding="utf8"))
    begin, end = stamp(log, "ARRIVAL start"), stamp(log, "ARRIVAL window=3")
    during = [row for row in found if row[1] > begin and row[0] < end]
    print(client)
    print(f"Client pauses during the visit: {len(during)}, {overlap(during, begin, end):.1f} ms in total, "
          f"longest {max((1000 * (b - a) for a, b, _ in during), default=0):.1f} ms")
    for row in slow_frames(log, found):
        cpu = "unknown" if row["cpu"] is None else f"{row['cpu']:.1f} ms"
        print(f"Frame {row['frame']}  {row['ms']:.1f} ms, {row['before']:.1f} ms before rendering  "
              f"GC {row['gc']:.1f} ms, {row['gc_before']:.1f} ms before rendering  render thread CPU {cpu}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("server", type=Path, nargs="+", help="Stopped server root with a matching Client root")
    for path in parser.parse_args().server:
        report(path)
