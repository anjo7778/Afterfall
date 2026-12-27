"""Read-only checks for matched seed-7211 visits. Run after both games have stopped."""
import argparse
import csv
from datetime import datetime
import hashlib
import json
from pathlib import Path
import re
from statistics import mean

from arrival_report import report
from verify_vehicles import verify


def fingerprint(world):
    """Run before launching either copy. Include the saved generator, chunks and data packs."""
    digest = hashlib.sha256()
    for path in sorted(world.rglob("*")):
        if path.is_file() and path.name != "session.lock":
            digest.update(path.relative_to(world).as_posix().encode() + b"\0")
            with path.open("rb") as data:
                digest.update(hashlib.file_digest(data, "sha256").digest())
    return digest.hexdigest()


def trace(client_log):
    rows = [tuple(map(int, row)) for row in re.findall(
        r"ARRIVAL trace=(\d+) startUs=(\d+) gapUs=(\d+) preUs=(-?\d+) skyUs=(-?\d+) "
        r"solidUs=(-?\d+) endUs=(-?\d+) loads=(\d+)", client_log)]
    if len(rows) != 60:
        raise ValueError("Require all 60 initial frame intervals")
    last = 0
    for i, (index, start, gap, pre, sky, solid, end, loads) in enumerate(rows, 1):
        stamps = [value for value in (pre, sky, solid, end) if value != -1]
        if index != i or not gap or start - last not in (0, 1) or stamps != sorted(stamps) or any(
                not 0 <= value <= gap for value in stamps):
            raise ValueError(f"Inconsistent frame trace at {i}")
        last = start + gap
    return rows


def stamp(log, marker):
    line = next((line for line in log.splitlines() if marker in line), None)
    if not line:
        raise ValueError(f"Missing {marker}")
    return datetime.strptime(line[1:line.index("]")], "%d%b%Y %H:%M:%S.%f").timestamp()


def load_window(samples, begin, end):
    window = [(t, cpu) for t, cpu in samples if begin <= t <= end]
    times = [t for t, cpu in window]
    if not times or times[0] - begin > 2.5 or end - times[-1] > 2.5:
        raise ValueError("Missing CPU coverage at window boundary")
    if any(not 0 <= cpu <= 100 for t, cpu in window) or any(
            not 0 < b - a <= 2.5 for a, b in zip(times, times[1:])):
        raise ValueError("Invalid or incomplete CPU samples")
    return mean(cpu for t, cpu in window)


def run_loads(samples, start, finish, preparing=None, ready=None):
    """Return CPU means. Short preparation is compared over a 15-second startup window."""
    loads = {"visit": load_window(samples, start, finish),
             "initial": load_window(samples, start, start + 15)}
    if preparing is not None:
        end = max(ready, preparing + 15)
        if ready < preparing or end > start:
            raise ValueError("Client visit overlaps the server startup window")
        loads["preparation"] = load_window(samples, preparing, ready)
        loads["startup"] = load_window(samples, preparing, end)
    return loads


def read_run(server, reference, mode):
    client = server.with_name(server.name + "Client")
    s, c = [(p / "logs/latest.log").read_text(encoding="utf8") for p in (server, client)]
    if mode not in {"normal", "cold"}:
        raise ValueError("Unknown run mode")
    prepared = mode != "cold"
    if (("STAGE preparing" in s) != prepared or "STAGE initial quota" in s
            or "STAGE pacing" in s):
        raise ValueError("Wrong preparation or quota mode")
    report(server, client, radius=4 if prepared else None, simulated=True)
    verify(reference, server, visit=True)
    profile = json.loads((server / "arrival.json").read_text())
    if (profile["dimensions"] != [854, 480] or profile["priority"] != "below-normal"
            or profile["fixture"] != fingerprint(reference) or profile["processors"] != 2
            or profile["heap"] != "3G" or profile["collector"] != "G1"):
        raise ValueError("Wrong fixture, processor, heap or collector settings")
    for path in (server, client):
        if "Using G1" not in (path / "perf-gc.log").read_text():
            raise ValueError("Expected G1")
        jars = sorted(hashlib.sha256(jar.read_bytes()).hexdigest() for jar in (path / "mods").glob("*.jar"))
        if len(jars) != 7 or jars != profile["jars"]:
            raise ValueError("Different vehicle profiles")
    props = (server / "server.properties").read_text().splitlines()
    config = (server / "config/zct_cities-common.toml").read_text().splitlines()
    if not {"generateCities = true", "warmupRadius = 2500", "generateVehicles = true"} <= set(config):
        raise ValueError("Changed ZCT settings")
    opts = (client / "options.txt").read_text().splitlines()
    if not {"server-ip=127.0.0.1", "view-distance=4", "simulation-distance=5", "max-players=1"} <= set(props):
        raise ValueError("Wrong server settings")
    if not {"renderDistance:4", "simulationDistance:5", "maxFps:30", "enableVsync:false"} <= set(opts):
        raise ValueError("Wrong client settings")
    traffic = re.search(r"ARRIVAL traffic peakGapUs=(\d+) sent=\[([\d, ]+)\]", s)
    if not traffic:
        raise ValueError("Missing server traffic")
    sent = [int(x) for x in traffic[2].split(",")]
    if len(sent) != 100:
        raise ValueError("Incomplete server traffic")
    batch = next((n for n in sent if n), 0)
    rows = trace(c)
    worst = max(rows, key=lambda row: row[2])
    print("First nonzero tick sends, total sends and peak server gap (ms)", batch, sum(sent), int(traffic[1]) / 1000)
    print("First and worst initial intervals (ms)", rows[0][2] / 1000, worst[2] / 1000)
    print("Worst interval index, start/gap/pre/sky/solid/end in us and loads", *worst)
    with (server / "load.csv").open() as f:
        samples = [(float(row["epoch"]), float(row["cpu"])) for row in csv.DictReader(f)]
    start = stamp(c, "ARRIVAL start")
    preparation = (stamp(s, "STAGE preparing"), stamp(s, "STAGE READY")) if prepared else ()
    loads = run_loads(samples, start, stamp(c, "ARRIVAL window=3"), *preparation)
    print("Host CPU means", {key: round(value, 1) for key, value in loads.items()})
    return profile, loads


def match(left, right):
    if left[0] != right[0]:
        raise ValueError("Profiles do not match")
    for measurement in (left[1], right[1]):
        if not {"visit", "initial"} <= measurement.keys() or any(
                not 0 <= cpu <= 65 for cpu in measurement.values()):
            raise ValueError("Missing load evidence or busy host")
        if ("preparation" in measurement) != ("startup" in measurement):
            raise ValueError("Missing startup load evidence")
    # A two-second preparation has only a few samples. Cap it, but match the startup window.
    for key in (left[1].keys() & right[1].keys()) - {"preparation"}:
        if abs(left[1][key] - right[1][key]) > 8:
            raise ValueError(f"Unmatched {key} CPU load")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("control", type=Path, help="Prepared with ordinary first batch")
    parser.add_argument("other", type=Path, help="Unprepared server")
    args = parser.parse_args()
    match(read_run(args.control, args.reference, "normal"), read_run(args.other, args.reference, "cold"))
    print("PASS matched settings and sampled load")
