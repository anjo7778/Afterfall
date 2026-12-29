"""Sequential recovery restart checks for disposable hosted worlds only."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def matches(path, wanted):
    return path.is_file() and not path.is_symlink() and digest(path) == wanted


def complete(folder, expected):
    files = set()
    for path in folder.rglob("*"):
        if path.is_symlink():
            return False
        if path.is_file():
            files.add(path.relative_to(folder))
    return files == set(expected) and all(matches(folder / key, sha) for key, sha in expected.items())


def recover(case, source, world, stop):
    # The separate pre-fault seal fixes the generation. Never vote across different saves.
    seal = (case.parent / "generation.sha256").read_text()
    manifest = next((case / name for name in ("primary.sha256", "mirror.sha256")
                     if matches(case / name, seal)), None)
    if manifest is None:
        return "blocked-manifest"
    expected = {}
    for line in manifest.read_text().splitlines():
        sha, relative = line.split("  ", 1)
        key = Path(relative)
        require(not key.is_absolute() and ".." not in key.parts and key not in expected, "Bad file list")
        expected[key] = sha
    require(Path("level.dat") in expected, "Missing world metadata")
    if world.exists():
        require(not world.is_symlink() and complete(world, expected), "Reject incomplete published world")
        return "unchanged"

    plan = {}
    for key, sha in expected.items():
        choice = next((folder for folder in (source, case / "primary", case / "mirror")
                       if matches(folder / key, sha)), None)
        if choice is None:
            return "blocked-file"
        if choice != source:
            plan[key] = choice

    selected = "-".join(sorted(folder.name for folder in plan.values()))

    def boundary(name):
        if stop == name:
            with (case / "interruption").open("x") as out:
                out.write(name + " " + selected)
                out.flush()
                os.fsync(out.fileno())
            os._exit(87)  # Only this disposable Python process, before any game launch.

    # Partial directories are never reused. Only the verified rename can publish a world.
    stage = Path(tempfile.mkdtemp(prefix="stage-", dir=case))
    for index, key in enumerate([*plan, *(k for k in expected if k not in plan)]):
        path = stage / key
        path.parent.mkdir(exist_ok=True, parents=True)
        with (plan.get(key, source) / key).open("rb") as inp, path.open("xb") as out:
            if index == 0 and stop == "mid-file":
                length = os.fstat(inp.fileno()).st_size
                require(length > 1, "Empty repair")
                out.write(inp.read(length // 2))
                out.flush()
                os.fsync(out.fileno())
                boundary("mid-file")
            shutil.copyfileobj(inp, out)
            out.flush()
            os.fsync(out.fileno())
        if index == 0 and len(plan) > 1:
            boundary("between-files")
    require(complete(stage, expected), "Staging verification failed")
    boundary("verified")
    stage.rename(world)
    boundary("published")
    require(complete(world, expected), "Publication verification failed")
    return "published-" + selected


def paths():
    root = Path(os.environ["RUNNER_TEMP"]) / "food-restart"
    order = os.environ["AF_TORN_ORDER"]
    require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("AF_LIVE_RUNNER") == "github-hosted"
            and os.environ.get("AF_RECOVERY_TRIAL") == "true" and order in ("F", "G", "H", "I", "J")
            and not root.is_symlink() and (root / "live-cut-marker").read_text() == "active-86",
            "Expected isolated hosted restart")
    return root, order


def exercise(graph, region, scan, damage_graph, damage_records):
    root, order = paths()
    source = root / ("fault-" + order)
    world = root / "world"
    case = root / ("restart-" + order)
    case.mkdir()
    primary, mirror = case / "primary", case / "mirror"

    def provision():
        for dest, original in ((primary, "committed"), (mirror, "mirror")):
            shutil.copytree(root / original, dest)
            shutil.copyfile(root / (original + ".sha256"), case / (dest.name + ".sha256"))
            require(not scan(dest), "Invalid initial replica")

    provision()
    require(not world.exists() and graph in scan(source), "Expected fault before restart")

    def launch(stop="none"):
        proc = subprocess.run([sys.executable, __file__, stop], stdout=subprocess.PIPE, text=True, check=False)
        if stop != "none":
            chosen = {"F": "mirror", "G": "mirror-primary", "H": "mirror-mirror",
                      "I": "mirror-primary", "J": "primary-primary"}[order]
            require(proc.returncode == 87 and (case / "interruption").read_text() == stop + " " + chosen,
                    "Wrong interruption")
            print("AF_STOP", order, stop, chosen, "exit=87", flush=True)
            return
        require(proc.returncode == 0, "Recovery process failed")
        return proc.stdout.strip()

    # Prove refusal on disposable recovery inputs with no usable same-generation copy.
    if order in ("F", "G", "H"):
        if order == "F":
            damage_graph(primary / graph)
            damage_graph(mirror / graph)
        elif order == "G":
            for folder in (primary, mirror):
                damage_records(folder / region, (0, 1))
        else:
            for name in ("primary.sha256", "mirror.sha256"):
                (case / name).write_bytes(b"truncated")
        refusal = "blocked-manifest" if order == "H" else "blocked-file"
        require(launch() == refusal and not world.exists() and not list(case.glob("stage-*")), "Unsafe recovery")
        print("AF_REFUSE", order, refusal, "staged=0 published=0", flush=True)
        case.rename(root / ("rejected-" + order))
        case.mkdir()
        provision()

    if order == "F":
        damage_graph(primary / graph)
    elif order == "G":
        damage_records(primary / region, (0, 1))
        damage_graph(mirror / graph)
    elif order == "H":
        (case / "primary.sha256").write_bytes(b"truncated")
        damage_records(primary / region, (0, 1))
        damage_graph(primary / graph)
    elif order == "I":
        damage_graph(primary / graph)
        damage_records(mirror / region, (0, 1))

    stop = {"F": "mid-file", "G": "between-files", "H": "verified",
            "I": "published", "J": "verified"}[order]
    launch(stop)
    require(world.exists() == (stop == "published"), "Wrong publication boundary")
    stages = list(case.glob("stage-*"))
    if stop == "published":
        require(not stages and not scan(world), "Published image incomplete")
        stamp = world.stat().st_ino
    else:
        require(len(stages) == 1, "Expected one interrupted stage")
        stage = stages[0]
        if stop == "mid-file":
            require((stage / graph).stat().st_size == (mirror / graph).stat().st_size // 2, "Wrong prefix")
        elif stop == "between-files":
            require(sum((stage / key).exists() for key in (region, graph)) == 1, "Missed file boundary")
        else:
            require(not scan(stage), "Bad verified stage")
        if order == "J":
            damage_graph(stage / graph)
            damage_records(primary / region, (0, 1))
            damage_graph(primary / graph)

    result = launch()
    wanted = {"F": "published-mirror", "G": "published-mirror-primary", "H": "published-mirror-mirror",
              "I": "unchanged", "J": "published-mirror-mirror"}[order]
    require(result == wanted and not scan(world), "Wrong checkpoint selection")
    if stop == "published":
        require(world.stat().st_ino == stamp, "Published directory replaced")
    require(launch() == "unchanged" and not scan(world), "Replay changed the world")
    print("AF_RESTART", order, stop, result, "repeat=unchanged verified=true", flush=True)


if __name__ == "__main__":
    root, order = paths()
    print(recover(root / ("restart-" + order), root / ("fault-" + order), root / "world", sys.argv[1]))
