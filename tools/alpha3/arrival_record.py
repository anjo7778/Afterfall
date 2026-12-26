"""Start this before the server in a fresh benchmark directory. No game settings are changed."""
import argparse
import csv
import hashlib
import json
from pathlib import Path
from statistics import mean
import time

from arrival_pair import fingerprint


def profile(server, binary):
    jars = sorted(hashlib.sha256(p.read_bytes()).hexdigest() for p in (server / "mods").glob("*.jar"))
    if len(jars) != 7 or not (server / "world/level.dat").is_file():
        raise ValueError("Expected the extended vehicle profile and an unopened fixture copy")
    # Planned launch parameters. Verify actual JVM settings separately in the flight recording.
    return dict(fixture=fingerprint(server / "world"), processors=2, collector="G1", heap="3G",
                jars=jars, dimensions=[854, 480], priority="below-normal",
                binary=hashlib.sha256(binary.read_bytes()).hexdigest())


def record(server, binary):
    import psutil

    log = server / "logs/latest.log"
    paths = (server / "arrival.json", server / "load.csv")
    if log.exists() or any(p.exists() for p in paths):
        raise FileExistsError("Use a fresh benchmark directory")
    planned = profile(server, binary)
    idle = [psutil.cpu_percent(interval=1) for _ in range(8)]
    if mean(idle) > 30 or max(idle) > 50:
        raise ValueError(f"Wait for a quieter window. Preflight CPU samples {idle}")
    with paths[0].open("x") as out:
        json.dump(planned, out)
    with paths[1].open("x", newline="") as out:
        writer = csv.writer(out)
        writer.writerow(("epoch", "cpu"))
        print("Start the isolated server now. Preflight CPU samples", idle, flush=True)
        for _ in range(900):
            cpu = psutil.cpu_percent(interval=1)
            writer.writerow((time.time(), cpu))
            out.flush()
            if log.is_file() and "All dimensions are saved" in log.read_text(encoding="utf8", errors="replace"):
                return
    raise TimeoutError("Recording ended without a server save marker")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path)
    parser.add_argument("binary", type=Path, help="Identical trial artifact for both runs")
    args = parser.parse_args()
    record(args.server, args.binary)
