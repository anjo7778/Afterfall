"""Disposable cold storage only. Validate complete saves against a separately pinned commit."""
import json
import os
from pathlib import Path
import shutil
import sys

from restart_guard import complete, digest, matches, require


def checkpoint(folder, generation):
    folder.mkdir()
    data = folder / "world"
    shutil.copytree(world, data)
    files = {str(p.relative_to(data)): digest(p) for p in sorted(data.rglob("*")) if p.is_file()}
    require("level.dat" in files and "region/r.0.0.mca" in files, "Missing cold storage")
    manifest = folder / "manifest.json"
    manifest.write_text(json.dumps({"generation": generation, "files": files}, sort_keys=True))
    seal = digest(manifest)
    (folder / "seal").write_text(seal)
    return seal


def select(candidates, pinned, generation):
    # Never infer recency from a name, timestamp, candidate order or successful deserialization.
    if not pinned or len(pinned) != 64 or any(c not in "0123456789abcdef" for c in pinned):
        return None
    for candidate in candidates:
        seal = candidate / "seal"
        if not seal.is_file() or seal.is_symlink() or seal.read_bytes() != pinned.encode("ascii"):
            continue
        manifest = candidate / "manifest.json"
        if not matches(manifest, pinned):
            continue
        record = json.loads(manifest.read_bytes())
        files = {Path(name): sha for name, sha in record["files"].items()}
        if record["generation"] == generation and complete(candidate / "world", files):
            return candidate, files
    return None


def exercise():
    pinned = (root / "return.pin").read_text()
    stale = (old / "seal").read_text()
    require(stale != pinned and select([old], stale, 1), "Expected distinct valid outage")
    region = Path("region/r.0.0.mca")
    require(digest(old / "world" / region) != digest(current / "world" / region), "Unchanged food")
    bad = root / "bad-seal"
    mixed = root / "mixed"
    shutil.copytree(current, bad)
    shutil.copytree(current, mixed)
    shutil.copyfile(old / "world" / region, mixed / "world" / region)
    world.rename(root / "original-return")
    cases = []

    def reject(name, candidates, pin):
        require(select(candidates, pin, 2) is None and not world.exists(), "Unsafe selection " + name)
        cases.append(name)

    for label, value in (("truncated", pinned[:30]), ("stale-seal", stale),
                         ("bit-flip", ("1" if pinned[0] == "0" else "0") + pinned[1:])):
        (bad / "seal").write_text(value)
        reject(label, [bad, old], pinned)
    (bad / "seal").rename(bad / "missing-seal")
    reject("missing-seal", [old, bad], pinned)
    reject("stale-only", [old], pinned)
    reject("mixed-region", [mixed, old], pinned)
    reject("missing-pin", [old, current], "")
    reject("older-pin", [current, old], stale)
    reject("damaged-pin", [current, old], "0" * 64)
    print("AF_SEAL refused", ",".join(cases), "published=0")
    for candidates in ([old, mixed, bad, current], [current, bad, mixed, old]):
        chosen, files = select(candidates, pinned, 2)
        require(chosen == current, "Wrong generation")
    stage = root / "selected"
    shutil.copytree(chosen / "world", stage)
    require(complete(stage, files), "Changed during staging")
    stage.rename(world)
    require(complete(world, files), "Incomplete publication")
    print("AF_SEAL selected=2 orders=2 complete=true")


root = Path(os.environ["RUNNER_TEMP"]) / "food-restart"
world = root / "world"
require(os.environ.get("AF_SEAL_RUNNER") == "github-hosted" and os.environ.get("GITHUB_ACTIONS") == "true"
        and os.environ.get("AF_HYDRO_FOOD") == "true" and not root.is_symlink()
        and world.is_dir() and not world.is_symlink(), "Hosted disposable storage only")
old, current = root / "sealed-outage", root / "sealed-return"
phase = sys.argv[1]
require(phase in ("outage", "return") and f"AF_FOOD PASS {phase} hydro stock=7 drops=0"
        in (root / "logs/latest.log").read_text(), "Missing completed food phase")
if phase == "outage":
    checkpoint(old, 1)
else:
    pin = checkpoint(current, 2)
    with (root / "return.pin").open("x") as output:
        output.write(pin)
    exercise()
