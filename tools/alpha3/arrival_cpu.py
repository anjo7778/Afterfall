"""Split host CPU between the paired game JVMs and everything else, using stopped recordings.

Diagnostic only. It never accepts or rejects a run. arrival_pair.py keeps the load rules.
Reads jdk.CPULoad events alone, so no process names or command lines are exported.
"""
import argparse
from datetime import datetime
import json
import os
from pathlib import Path
import shutil
import subprocess

from arrival_pair import load_window, stamp


def parse(text):
    """Return sorted (epoch, machine percent, JVM percent) rows from jfr print --json output."""
    rows = []
    for event in json.loads(text)["recording"]["events"]:
        if event["type"] != "jdk.CPULoad":
            continue
        values = event["values"]
        machine, jvm = float(values["machineTotal"]), float(values["jvmUser"]) + float(values["jvmSystem"])
        if not (0 <= machine <= 1.01 and 0 <= jvm <= 1.01):
            raise ValueError(f"Invalid CPU load event {values}")
        rows.append((datetime.fromisoformat(values["startTime"]).timestamp(),
                     min(100.0, machine * 100), min(100.0, jvm * 100)))
    if not rows:
        raise ValueError("No CPU load events")
    return sorted(rows)


def read(recording):
    home = os.environ.get("JAVA_HOME")
    tool = shutil.which("jfr", path=str(Path(home) / "bin") if home else None) or shutil.which("jfr")
    if not tool:
        raise FileNotFoundError("The JDK jfr tool is required")
    result = subprocess.run([tool, "print", "--json", "--events", "jdk.CPULoad", str(recording)],
                            check=True, capture_output=True, encoding="utf8")
    return parse(result.stdout)


def breakdown(server, client, begin, end):
    """Return mean machine, server, client and other CPU. Client is None before it was recorded."""
    machine = load_window([(t, m) for t, m, _ in server], begin, end)
    own = load_window([(t, j) for t, _, j in server], begin, end)
    game = None
    if client[0][0] <= end:
        game = load_window([(t, j) for t, _, j in client], begin, end)
        machine = (machine + load_window([(t, m) for t, m, _ in client], begin, end)) / 2
    return machine, own, game, machine - own - (game or 0)


def busiest(server, client, begin, end, count=5):
    """Return (epoch, other percent) for the seconds with the most load outside both games."""
    rows = []
    for t, machine, own in server:
        if not begin <= t <= end:
            continue
        near = min(client, key=lambda row: abs(row[0] - t))
        if abs(near[0] - t) <= 1.5:
            rows.append((t, (machine + near[1]) / 2 - own - near[2]))
    return sorted(rows, key=lambda row: -row[1])[:count]


def windows(server_log, client_log):
    start = stamp(client_log, "ARRIVAL start")
    result = {}
    if "STAGE preparing" in server_log:
        begin, ready = stamp(server_log, "STAGE preparing"), stamp(server_log, "STAGE READY")
        result["preparation"] = begin, ready
        result["startup"] = begin, max(ready, begin + 15)
    result["initial"] = start, start + 15
    result["visit"] = start, stamp(client_log, "ARRIVAL window=3")
    return result


def report(root):
    guest = root.with_name(root.name + "Client")
    logs = [(p / "logs/latest.log").read_text(encoding="utf8") for p in (root, guest)]
    server, client = read(root / "perf.jfr"), read(guest / "perf.jfr")
    print(root)
    spans = windows(*logs)
    for name, (begin, end) in spans.items():
        try:
            machine, own, game, other = breakdown(server, client, begin, end)
        except ValueError as problem:
            print(f"{name:12} unavailable: {problem}")
            continue
        shown = "not recorded yet" if game is None else f"{game:.1f}%"
        print(f"{name:12} machine {machine:.1f}%  server {own:.1f}%  client {shown}  other {other:.1f}%")
    for t, other in busiest(server, client, *spans["visit"]):
        print(f"Busiest outside the games: {datetime.fromtimestamp(t):%H:%M:%S}  {other:.1f}%")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path, nargs="+", help="Stopped server root with a matching Client root")
    for path in parser.parse_args().server:
        report(path)
