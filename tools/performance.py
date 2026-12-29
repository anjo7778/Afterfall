"""Install locked client dependencies on GitHub-hosted runners or compare the two disposable profiles."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from urllib.parse import unquote, urlparse

root = Path(__file__).resolve().parents[1]
build = root / "build"
profiles = {"baseline": "alpha1ClientCheck", "optimized": "performanceClientCheck"}
shared = {"Fsvx2bdR", "qyVF9oeo"}
performance = {"AANobbMI", "gvQqBUqZ", "uXXizFIs", "nmDcB62a", "5ZwdcRci", "NNAgCjsB"}


def install():
    index = json.loads((root / "pack/performance/modrinth.index.json").read_text())
    seen = set()
    for item in index["files"]:
        url, = item["downloads"]
        address = urlparse(url)
        pieces = unquote(address.path).split("/")
        if (address.scheme != "https" or address.netloc != "cdn.modrinth.com" or len(pieces) != 6
                or pieces[1] != "data" or pieces[3] != "versions" or not pieces[5].endswith(".jar")
                or "mods/" + pieces[5] != item["path"]):
            raise ValueError("Invalid dependency link")
        project = pieces[2]
        if project not in shared | performance or project in seen:
            raise ValueError(project)
        seen.add(project)
        content = subprocess.check_output(["curl", "--fail", "--silent", "--show-error", "--retry", "2",
                                           "--proto", "=https", url])
        if (len(content) != item["fileSize"] or hashlib.sha512(content).hexdigest() != item["hashes"]["sha512"]
                or hashlib.sha1(content).hexdigest() != item["hashes"]["sha1"]):
            raise ValueError("Incorrect binary for " + project)
        for label, directory in profiles.items():
            if label == "baseline" and project not in shared:
                continue
            out = build / directory / item["path"]
            out.parent.mkdir(parents=True, exist_ok=True)
            with out.open("xb") as stream:
                stream.write(content)
        print("Verified", pieces[5])
    if seen != shared | performance:
        raise ValueError("Incomplete dependency set")


def read(label):
    log = (build / (label + ".log")).read_text(errors="replace")
    if "AF_PERF " + label + " verified" not in log:
        raise ValueError("Missing mod check for " + label)
    rows = {}
    scene = "survival"
    for line in log.splitlines():
        if "AF_ROUTE profile=" in line:
            scene = line.split("AF_ROUTE profile=")[1].split()[0]
        if "AF_PROFILE seconds=" not in line:
            continue
        if scene in rows:
            raise ValueError("Duplicate scene " + scene)
        rows[scene] = dict(re.findall(r"(\w+)=([^ ]+)", line))
    if set(rows) != {"normal", "wild", "survival", "crowd"}:
        raise ValueError("Missing scene")
    direct, cached = re.findall(r"AF_LOAD reads=128 directNs=(\d+) cachedNs=(\d+)", log)[0]
    scalar, grid = re.findall(r"AF_PLANNING chunks=384 scalarUs=(\d+) gridUs=(\d+)", log)[0]
    return rows, (int(direct), int(cached), int(scalar), int(grid))


def compare():
    a, timings_a = read("baseline")
    b, timings_b = read("optimized")
    table = ["## Afterfall performance comparison", "",
             "| Scene | Metric | Baseline | Six mods | Change |", "|---|---|---:|---:|---:|"]
    for scene in a:
        for field in ("window", "distance", "vsync", "localOutbreak", "localInfection"):
            if a[scene][field] != b[scene][field]:
                raise ValueError("Different " + field)
        for field in ("avgFPS", "p95ms", "p99ms", "over50ms", "integratedTPS", "peakSampledHeapMiB"):
            before, after = a[scene][field], b[scene][field]
            change = f"{(float(after)/float(before)-1)*100:+.1f}%" if float(before) else "n/a"
            table.append(f"| {scene} | {field} | {before} | {after} | {change} |")
    table.extend(["", "### Focused checks on identical inputs", "",
                  "| Profile | 128 armor loads, direct / cached (µs) | 384 chunks, scalar / batched (µs) |",
                  "|---|---:|---:|"])
    watch = []
    for name, (direct, cached, scalar, grid) in (("Baseline", timings_a), ("Six mods", timings_b)):
        table.append(f"| {name} | {direct/1000:.2f} / {cached/1000:.2f} | {scalar} / {grid} |")
        if cached >= direct or grid >= scalar:
            watch.append(f"{name} focused timing needs more samples")
    # Both profiles include the same Afterfall code. Watch for tradeoffs without treating
    # hosted software rendering or a single heap sample as a player hardware benchmark.
    for scene, row in b.items():
        def ratio(field):
            return float(row[field]) / max(1, float(a[scene][field]))
        flags = []
        if ratio("avgFPS") < .90:
            flags.append("average FPS down >10%")
        if ratio("p95ms") > 1.15:
            flags.append("p95 frame time up >15%")
        if int(row["over50ms"]) > int(a[scene]["over50ms"]) + 5:
            flags.append("more than five extra frames over 50 ms")
        if float(row["integratedTPS"]) < 19.5:
            flags.append("integrated TPS below 19.5")
        if ratio("peakSampledHeapMiB") > 1.20:
            flags.append("sampled heap up >20%")
        if flags:
            watch.append(scene + " — " + ", ".join(flags))
    table.extend(["", "### Watch items for the six-mod comparison", "",
                  "Both profiles use this commit. Review repeated signals across comparable runs before changing code.",
                  "These software-rendered samples cannot establish a PC frame-rate floor.", ""])
    table.extend("- " + item for item in (watch or ["No watch thresholds crossed."]))
    report = "\n".join(table)
    print(report)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(report, file=summary)


if __name__ == "__main__":
    if os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted" or os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("Hosted CI only")
    {"install": install, "compare": compare}[sys.argv[1]]()
