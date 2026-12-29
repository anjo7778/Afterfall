"""Hosted fallback only. Stop at the first confirmed actual street, incomplete row or failure."""
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys

SEEDS = range(1004, 1011)
ROOT = Path("build/arrivalSeed")
PROFILE = Path("build/seed-imports")
INIT = "src/arrivalseed/arrival-seed.init.gradle"
MODS = {
    "zct_cities-0.58.0.jar": "3f48a94baa2aa31646a9ff4d3a13d172a3fbc976bb45ee324ee603dc3ae70245",
    "tacz.jar": "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1",
    "lrtactical.jar": "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92"
                      "ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a",
}
URLS = {
    "tacz.jar": "https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar",
    "lrtactical.jar": "https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar",
}


def require(ok):
    if not ok:
        raise ValueError()


def checked(*args, seconds=180):
    return subprocess.run(args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          check=True, timeout=seconds).stdout


def verify_mods(profile):
    files = profile / "mods"
    require(not files.is_symlink() and {p.name for p in files.iterdir()} == set(MODS))
    for name, expected in MODS.items():
        path = files / name
        require(path.is_file() and not path.is_symlink())
        with path.open("rb") as stream:
            require(hashlib.file_digest(stream, "sha512" if len(expected) == 128 else "sha256").hexdigest() == expected)


def stage():
    global phase
    require(os.environ["RUNNER_ENVIRONMENT"] == "github-hosted" and os.environ["GITHUB_ACTIONS"] == "true")
    require(os.environ["GITHUB_REPOSITORY"] == "anjo7778/Afterfall" and os.environ["GITHUB_RUN_ATTEMPT"] == "1")
    require(os.environ["GITHUB_REF"] == "refs/heads/codex/ci-alpha3-zct" and os.environ["GITHUB_EVENT_NAME"] == "push")
    require(len(sys.argv) == 1 and sys.version_info >= (3, 11))
    Path("build").mkdir()
    # Guard all simulated columns against a later unload, including cached surfaces.
    # This affects only the temporary fixture. Never modify ResidentStreet or the base sources.
    fixture = Path("src/arrivalseed/java/dev/afreach/SeedPreflight.java")
    source = fixture.read_text()
    anchor = "case SEARCHING -> {"
    require(source.count(anchor) == 1)
    fixture.write_text(source.replace(anchor, anchor + """
                if (!resident(level, radius + ResidentStreet.REACH)) {
                    end("incomplete why=chunk_unloaded");
                    return;
                }"""))
    phase = "fixture_checks"
    tests = checked(sys.executable, "-I", "-B", "-m", "unittest", "discover", "-s", "tools/alpha3",
                    "-p", "test_arrival_seed.py", seconds=30)
    require(re.search(rb"Ran 4 tests in [^\n]+\n\nOK\s*\Z", tests))
    judge = runpy.run_path("tools/alpha3/arrival_seed_check.py")["judge"]
    require(callable(judge))
    phase = "imports"
    checked(sys.executable, "-I", "-B", "tools/alpha3/vehicle_profile.py", "build/no-jars",
            PROFILE, "--download", "--zct-only")
    for name, url in URLS.items():
        checked("curl", "--fail", "--silent", "--location", "--proto", "=https", "--proto-redir",
                "=https", "--max-time", "150", "--output", PROFILE/"mods"/name, url)
    verify_mods(PROFILE)
    print("AF3_GROUP1 READY checks=4 imports=3", flush=True)
    return judge


def evidence(log, seed, judge):
    global phase
    phase = "evidence_counts"
    marker = "AF_SEED "
    rows = [s.partition(marker)[2].strip() for s in log.splitlines() if marker in s]
    save = "All dimensions are saved"
    diagnostics["counts"] = {
        "markers": log.count("AF_SEED"), "rows": len(rows), "saves": log.count(save),
        **{name: log.count(marker + name) for name in ("start", "arrival", "result", "done")},
        **{key: log.count(marker + "result=" + key) for key in ("measured", "no_city", "incomplete")},
    }
    # Observe only a unique bounded numeric radius, even when another gate fails first.
    arrivals = [r for r in rows if r.startswith("arrival ")]
    if len(arrivals) == 1:
        values = re.findall(r"(?:^| )radius=([^ ]*)", arrivals[0])
        if len(values) == 1 and re.fullmatch(r"-?[0-9]{1,10}", values[0]):
            value = int(values[0])
            if -(2**31) <= value < 2**31:
                diagnostics["radius"] = value
    require(len(rows) == log.count("AF_SEED") == 4)
    phase = "evidence_order"
    require(rows[0].startswith("start ") and rows[1].startswith("arrival ")
            and rows[2].startswith("result=") and rows[3].startswith("done "))
    phase = "start_seed"
    require(rows[0].startswith(f"start seed={seed} "))
    phase = "loader"
    require(rows[0] == f"start seed={seed} neoforge=21.1.262")
    phase = "done_seed"
    require(rows[-1] == f"done seed={seed}")
    phase = "arrival_seed"
    require(rows[1].startswith(f"arrival seed={seed} "))
    phase = "arrival_format"
    arrival = re.fullmatch(rf"arrival seed={seed} x=(-?\d+) y=-?\d+ z=(-?\d+) spawn=(-?\d+),-?\d+,(-?\d+) radius=(\S+)", rows[1])
    require(arrival)
    phase = "radius"
    require(arrival[5] == "3" and diagnostics["radius"] == 3)
    phase = "spawn_offset"
    x, z, sx, sz = map(int, arrival.groups()[:4])
    require(max(abs(x-sx), abs(z-sz)) <= 3)
    phase = "save_count"
    require(log.count(save) == 1)
    phase = "save_order"
    require(log.index(marker + rows[2]) < log.index(save) < log.index(marker + rows[-1]))
    phase = "judge"
    kind, _, share = judge(log, seed, 0)
    if rows[2] == "result=no_city":
        phase = "no_city_kind"
        require(kind == "none")
        return "no_city", 0, 0, 0
    if re.fullmatch(r"result=incomplete why=(?:not_loaded|player_moved_or_chunks_forced|chunk_unloaded)", rows[2]):
        phase = "incomplete_kind"
        require(kind == "incomplete")
        return "incomplete", 0, 0, 0
    measured = re.fullmatch(r"result=measured possible=(\d+) fit=(\d+) actual=(true|false) without_city=(\d+) site=(.+)", rows[2])
    phase = "measurement_format"
    require(measured)
    phase = "measurement_bounds"
    possible, fit, actual, refused, site = measured.groups()
    possible, fit = int(possible), int(fit)
    require(0 <= fit <= possible <= 49 and int(refused) <= 8281 * 12)
    diagnostics.update(observed_fit=fit, observed_possible=possible, observed_actual=int(actual == "true"))
    phase = "site"
    if actual == "true":
        require(re.fullmatch(r"Site\[x=-?\d+, y=-?\d+, z=-?\d+, heading=[XZ], city=\["
                             r"zct_cities:[a-z0-9._/-]+@-?\d+(?:, zct_cities:[a-z0-9._/-]+@-?\d+)*\]\]", site))
    else:
        require(site == "null")
    if not possible or (actual == "true" and not fit):
        return "incomplete", fit, possible, int(actual == "true")
    phase = "judge_share"
    require(kind == ("street" if fit else "none") and share == fit / possible)
    return kind, fit, possible, int(actual == "true")


def run_one(seed, judge):
    global phase
    phase = "fresh"
    require(seed in SEEDS and not ROOT.exists())
    # Create a durable per-job claim before launch. Each finished client keeps its own entire directory.
    claim = Path(f"build/attempt-{seed}")
    claim.mkdir()
    print(f"AF3_GROUP1 ATTEMPT seed={seed}", flush=True)
    shutil.copytree(PROFILE, ROOT)
    require(list(ROOT.iterdir()) == [ROOT/"mods"])
    verify_mods(ROOT)
    phase = "client"
    command = ["timeout", "--kill-after=20s", "13m", "xvfb-run", "-a", "bash", "./gradlew",
               "-I", INIT, "-Pneo_version=21.1.262", f"-ParrivalSeed={seed}", "--no-daemon",
               "--no-configuration-cache", "--no-build-cache", "--no-parallel", "--no-scan",
               "--max-workers=1", "--console=plain", "-Porg.gradle.java.installations.auto-download=false",
               # Keep the executed compile gate and its source checks on later seeds as well.
               "compileJava", "--rerun", "runClient"]
    proc = subprocess.run(command, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    console = proc.stdout.decode(errors="replace")
    if proc.returncode:
        phase = "timeout" if proc.returncode in (124, 137) else "compile" if ":compileJava FAILED" in console else "client"
        raise ValueError()
    phase = "build"
    require(re.findall(r"^> Task :runClient\b(.*)$", console, re.M) == [""])
    require(console.count("BUILD SUCCESSFUL") == 1 and "BUILD FAILED" not in console)
    require(not re.search(r"^> Task :(runServer|runGameTestServer|runData|test|publish|build)\b", console, re.M))
    require(len(re.findall(r"^> Task :compileJava\s*$", console, re.M)) == 1)
    phase = "world"
    world = ROOT / "saves" / f"zct-seed-{seed}"
    require(list(world.parent.iterdir()) == [world] and not world.is_symlink())
    require((world/"level.dat").is_file() and (world/"level.dat").stat().st_size > 0)
    require(not any(p for pat in ("eula.txt", "crash-reports/*.txt", "hs_err_pid*") for p in Path(".").rglob(pat)))
    verify_mods(ROOT)
    options = (ROOT/"options.txt").read_text().splitlines()
    for key in ("renderDistance", "simulationDistance"):
        require([s for s in options if s.startswith(key + ":")] == [key + ":8"])
    path = ROOT/"logs/latest.log"
    require(path.is_file() and not path.is_symlink())
    log = path.read_text(encoding="utf-8")
    phase = "shutdown"
    require(not re.search(r"(?i)\bFATAL\b|crash report (?:saved|written)|exception in server tick loop|"
                          r"encountered an unexpected exception|OutOfMemoryError|mixin apply failed|"
                          r"(?:failed to|could not|couldn.t) (?:save|write (?:chunk|level|world|player))|"
                          r"(?:error|exception) (?:when |while )?saving|failed (?:chunk|level|world|player data) save",
                          log + "\n" + console))
    phase = "evidence"
    row = evidence(log, seed, judge)
    phase = "rename"
    ROOT.rename(claim/"profile")
    return row


def report(status, exc=None):
    # Never format an exception, a frame, or any piece of a log.
    lines = {"runner": [], "checker": []}
    if exc is not None:
        frame = exc.__traceback__
        while frame:
            code = frame.tb_frame.f_code
            if code is evidence.__code__:
                lines["runner"].append(frame.tb_lineno)
            elif Path(code.co_filename).name == "arrival_seed_check.py":
                lines["checker"].append(frame.tb_lineno)
            frame = frame.tb_next
    allowed = (ValueError, KeyError, IndexError, TypeError, AttributeError, UnicodeDecodeError,
               OverflowError, RuntimeError, AssertionError, SystemExit, PermissionError, OSError,
               FileNotFoundError, FileExistsError, NotADirectoryError, IsADirectoryError,
               subprocess.CalledProcessError, subprocess.TimeoutExpired, re.error)
    name = None if exc is None else type(exc).__name__ if type(exc) in allowed else "Other"
    summary = dict(diagnostics, stage=phase, exception=name, parser_lines=lines)
    print(f"AF3_GROUP1 {status} seed={current} " + json.dumps(summary, separators=(",", ":")), flush=True)


def main():
    global current, phase, diagnostics
    judge = stage()
    for count, current in enumerate(SEEDS, 1):
        diagnostics = {"radius": None, "counts": {}, "attempt": count}
        kind, fit, possible, actual = run_one(current, judge)
        diagnostics.update(fit=fit, possible=possible, actual=actual)
        if kind == "incomplete":
            phase = "incomplete"
            report("INCOMPLETE code=2")
            return 2
        phase = "decision"
        require(kind in ("no_city", "none", "street") and actual in (0, 1))
        if actual:
            require(kind == "street" and 1 <= fit <= possible <= 49)
            phase = "complete"
            report("ACTUAL_STREET code=0")
            return 0
        # A fit at another possible column cannot end the search.
        phase = "complete"
        report("CHECKED")
    print("AF3_GROUP1 NO_ACTUAL_STREET code=3 completed=7", flush=True)
    return 0


if __name__ == "__main__":
    current, phase = 0, "preflight"
    diagnostics = {"radius": None, "counts": {}}
    try:
        result = main()
    except (Exception, SystemExit) as exc:
        report("FAILED code=1", exc)
        result = 1
    sys.exit(result)
