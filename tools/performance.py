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
    if set(rows) != {"normal", "wild", "survival"}:
        raise ValueError("Missing scene")
    return rows


def compare():
    a, b = read("baseline"), read("optimized")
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
    report = "\n".join(table)
    print(report)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        print(report, file=summary)


if __name__ == "__main__":
    if os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted" or os.environ.get("GITHUB_ACTIONS") != "true":
        raise SystemExit("Hosted CI only")
    {"install": install, "compare": compare}[sys.argv[1]]()
