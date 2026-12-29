"""Hosted diagnostic for one fresh natural arrival. Only screened aggregates leave the runner."""
import hashlib
import json
import os
from pathlib import Path
import re
import importlib
import shutil
import subprocess
import sys

SEED = 1011
WHY_INIT = "src/arrivalwhy/arrival-why.init.gradle"
WHY = "AF_SEED_WHY"
RULES = ("gray_center", "gray_plus_2", "gray_minus_2", "light_plus_8", "light_minus_8",
         "andesite_near", "andesite_far", "not_open", "not_shared")
KEYS = ("lanes", "not_gray", "not_level", "level", *RULES, "fits", "turned", "closest")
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
    global phase, why
    require(os.environ["RUNNER_ENVIRONMENT"] == "github-hosted" and os.environ["GITHUB_ACTIONS"] == "true")
    require(os.environ["GITHUB_REPOSITORY"] == "anjo7778/Afterfall" and os.environ["GITHUB_RUN_ATTEMPT"] == "1")
    require(os.environ["GITHUB_REF"] == "refs/heads/codex/ci-alpha3-zct" and os.environ["GITHUB_EVENT_NAME"] == "push")
    require(len(sys.argv) == 1 and sys.version_info >= (3, 11))
    Path("build").mkdir()
    phase = "fixture_checks"
    # Both shell files are read as test data only. Neither is a launcher here.
    for suite in ("test_arrival_seed.py", "test_arrival_why.py"):
        tests = checked(sys.executable, "-I", "-B", "-m", "unittest", "discover", "-s", "tools/alpha3",
                        "-p", suite, seconds=30)
        require(re.search(rb"Ran 4 tests in [^\n]+\n\nOK\s*\Z", tests))
    phase = "reasons_check"
    classes = Path("build/why-check")
    classes.mkdir()
    checked("javac", "--release", "21", "-Xlint:all", "-d", classes,
            "src/arrivalcity/java/dev/afreach/ResidentStreet.java",
            "src/arrivalwhy/java/dev/afreach/StreetReasons.java",
            "src/arrivalwhy/check/dev/afreach/StreetReasonsCheck.java", seconds=120)
    result = checked("java", "-Xmx256m", "-cp", classes, "dev.afreach.StreetReasonsCheck", seconds=60)
    require(result.strip() == b"STREET REASONS CHECK: PASSED, 63 checks")
    phase = "prepare"
    tools = Path("tools/alpha3").resolve()
    sys.path.insert(0, str(tools))
    try:
        why = importlib.import_module("arrival_why")
    finally:
        sys.path.pop(0)
    require(Path(why.__file__).resolve() == tools/"arrival_why.py" and why.RULES == RULES)
    require(Path(why.arrival_seed_check.__file__).resolve() == tools/"arrival_seed_check.py")
    judge = why.arrival_seed_check.judge
    require(callable(judge) and callable(why.explain))
    original = Path("src/arrivalseed/java/dev/afreach/SeedPreflight.java")
    fixture = Path("build/arrivalWhy/java/dev/afreach/SeedPreflight.java")
    require(not fixture.exists() and why.main(["prepare"]) == 0)
    source = fixture.read_text(encoding="utf-8")
    require(source == why.derived(original.read_text(encoding="utf-8")) and source.count(WHY) == 1)
    # Preserve the existing residency check in the generated copy alone.
    anchor = "case SEARCHING -> {"
    require(source.count(anchor) == 1)
    fixture.write_text(source.replace(anchor, anchor + """
                if (!resident(level, radius + ResidentStreet.REACH)) {
                    end("incomplete why=chunk_unloaded");
                    return;
                }"""))
    require(fixture.is_file() and not fixture.is_symlink())
    phase = "imports"
    checked(sys.executable, "-I", "-B", "tools/alpha3/vehicle_profile.py", "build/no-jars",
            PROFILE, "--download", "--zct-only")
    for name, url in URLS.items():
        checked("curl", "--fail", "--silent", "--location", "--proto", "=https", "--proto-redir",
                "=https", "--max-time", "150", "--output", PROFILE/"mods"/name, url)
    verify_mods(PROFILE)
    print("AF3_GROUP1 READY checks=8 reasons=63 imports=3", flush=True)
    return judge


def screened_counters(log, result):
    global phase
    phase = "why_count"
    count = log.count(WHY)
    if not count:
        return None
    require(count == 1 and result != "result=no_city")
    phase = "why_order"
    lines = log.splitlines()
    index, = (i for i, row in enumerate(lines) if WHY in row)
    before, = (i for i, row in enumerate(lines) if "AF_SEED arrival " in row)
    after, = (i for i, row in enumerate(lines) if "AF_SEED result=" in row)
    require(before < index < after and re.search(r"(?:^|\s)AF_SEED_WHY ", lines[index]))
    payload = lines[index].partition(WHY + " ")[2]
    if payload == "unloaded":
        return None
    phase = "why_fields"
    fields = payload.split(" ")
    require(len(fields) == len(KEYS) + 1 and fields[-1] in ("same_elevation=true", "same_elevation=false"))
    gray_at_y = fields[-1] == "same_elevation=true"
    row = {}
    for key, token in zip(KEYS, fields[:-1], strict=True):
        value = token.removeprefix(key + "=")
        require(value != token and (re.fullmatch(r"0|[1-9][0-9]{0,4}", value) or (key == "closest" and value == "-1")))
        row[key] = int(value)
    phase = "why_totals"
    # Positive X and Z have equal counts. All six cells must be in the inclusive ring.
    lanes = 2 * sum(all(28**2 <= (dx + i)**2 + dz**2 <= 45**2 for i in range(6))
                    for dx in range(-45, 46) for dz in range(-45, 46))
    level, fits, closest = row["level"], row["fits"], row["closest"]
    require(row["lanes"] == lanes == row["not_gray"] + row["not_level"] + level)
    require(fits <= level and row["turned"] <= 3 * level)
    # Rule failures may overlap, but a fitting lane cannot fail any rule.
    require(all(row[k] <= level - fits for k in RULES) and sum(row[k] for k in RULES) >= level - fits)
    if not level:
        require(closest == -1 and not gray_at_y)
    else:
        require(0 <= closest <= 166 - 6 and (not fits or closest == 0))
        if closest == 0:
            require(all(row[k] < level for k in RULES[:7]))
        else:
            require(sum(row[k] for k in RULES[:7]) >= level)
    phase = "why_checker"
    parsed = why.explain(log)
    require(parsed is not None and parsed[0] == row and parsed[1] == str(gray_at_y).lower())
    return dict(row, gray_lane_at_player_y=gray_at_y)


def evidence(log, seed, judge):
    global phase
    phase = "evidence_counts"
    marker = "AF_SEED "
    rows = [s.partition(marker)[2].strip() for s in log.splitlines() if marker in s]
    save = "All dimensions are saved"
    diagnostics["counts"] = {
        "markers": log.count("AF_SEED") - log.count(WHY), "why": log.count(WHY),
        "rows": len(rows), "saves": log.count(save),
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
    require(len(rows) == diagnostics["counts"]["markers"] == 4 and log.count(WHY) <= 1)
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
    arrival = re.fullmatch(rf"arrival seed={seed} x=(-?\d+) y=(?P<home_y>-?\d+) z=(-?\d+) spawn=(-?\d+),-?\d+,(-?\d+) radius=(?P<radius>\S+)", rows[1])
    require(arrival)
    phase = "radius"
    require(arrival["radius"] == "3" and diagnostics["radius"] == 3)
    phase = "spawn_offset"
    x, _, z, sx, sz = map(int, arrival.groups()[:5])
    require(max(abs(x-sx), abs(z-sz)) <= 3)
    phase = "save_count"
    require(log.count(save) == 1)
    phase = "save_order"
    require(log.index(marker + rows[2]) < log.index(save) < log.index(marker + rows[-1]))
    counters = screened_counters(log, rows[2])
    phase = "judge"
    kind, _, share = judge(log, seed, 0)
    if rows[2] == "result=no_city":
        phase = "no_city_kind"
        require(kind == "none")
        return "no_city", 0, 0, 0, None, None
    if re.fullmatch(r"result=incomplete why=(?:not_loaded|player_moved_or_chunks_forced|chunk_unloaded)", rows[2]):
        phase = "incomplete_kind"
        require(kind == "incomplete")
        return "incomplete", 0, 0, 0, None, None
    measured = re.fullmatch(r"result=measured possible=(\d+) fit=(\d+) actual=(true|false) without_city=(\d+) site=(.+)", rows[2])
    phase = "measurement_format"
    require(measured)
    phase = "measurement_bounds"
    possible, fit, actual, refused, site = measured.groups()
    possible, fit = int(possible), int(fit)
    require(0 <= fit <= possible <= 49 and int(refused) <= 8281 * 12)
    diagnostics.update(observed_fit=fit, observed_possible=possible, observed_actual=int(actual == "true"))
    phase = "site"
    same_elevation = None
    if actual == "true":
        lane = re.fullmatch(r"Site\[x=-?\d+, y=(?P<site_y>-?\d+), z=-?\d+, heading=[XZ], city=\["
                            r"zct_cities:[a-z0-9._/-]+@-?\d+(?:, zct_cities:[a-z0-9._/-]+@-?\d+)*\]\]", site)
        require(lane)
        same_elevation = int(arrival["home_y"]) == int(lane["site_y"])
    else:
        require(site == "null")
    if not possible or (actual == "true" and not fit):
        return "incomplete", fit, possible, int(actual == "true"), same_elevation, None
    phase = "judge_share"
    require(kind == ("street" if fit else "none") and share == fit / possible)
    if counters is None:
        return "incomplete", fit, possible, int(actual == "true"), same_elevation, None
    phase = "why_agreement"
    # StreetReasons.fits counts lanes at home. The preflight fit counts eligible arrival columns.
    require((counters["fits"] > 0) == (actual == "true"))
    require(not same_elevation or counters["gray_lane_at_player_y"])
    return kind, fit, possible, int(actual == "true"), same_elevation, counters


def run_one(seed, judge):
    global phase
    phase = "fresh"
    require(seed == SEED and not ROOT.exists())
    # Create a durable per-job claim before launch. Each finished client keeps its own entire directory.
    claim = Path(f"build/attempt-{seed}")
    claim.mkdir()
    print(f"AF3_GROUP1 ATTEMPT seed={seed}", flush=True)
    shutil.copytree(PROFILE, ROOT)
    require(list(ROOT.iterdir()) == [ROOT/"mods"])
    verify_mods(ROOT)
    phase = "client"
    command = ["timeout", "--kill-after=20s", "13m", "xvfb-run", "-a", "bash", "./gradlew",
               "-I", INIT, "-I", WHY_INIT, "-Pneo_version=21.1.262", f"-ParrivalSeed={seed}", "--no-daemon",
               "--no-configuration-cache", "--no-build-cache", "--no-parallel", "--no-scan",
               "--max-workers=1", "--console=plain", "-Porg.gradle.java.installations.auto-download=false",
               "runClient"]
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
    phase = "compiled_fixture"
    compiled = Path("build/classes/java/main/dev/afreach")
    require((compiled/"StreetReasons.class").is_file() and not (compiled/"StreetReasonsCheck.class").exists())
    require(b"AF_SEED_WHY" in (compiled/"SeedPreflight.class").read_bytes())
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
            if code in (evidence.__code__, screened_counters.__code__):
                lines["runner"].append(frame.tb_lineno)
            elif Path(code.co_filename).name in ("arrival_seed_check.py", "arrival_why.py"):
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
    global current, phase
    judge = stage()
    current = SEED
    kind, fit, possible, actual, same_elevation, counters = run_one(current, judge)
    phase = "decision"
    diagnostics.update(fit=fit, possible=possible, actual=actual)
    if actual:
        require(type(same_elevation) is bool)
        diagnostics["same_elevation"] = same_elevation
    if kind in ("no_city", "incomplete"):
        # No city is a valid negative for the street check, but leaves the reasons survey incomplete.
        phase = "no_city_no_counters" if kind == "no_city" else "incomplete"
        report("INCOMPLETE code=2")
        return 2
    require(kind in ("none", "street") and actual in (0, 1) and counters is not None)
    diagnostics["reasons"] = counters
    if actual:
        require(kind == "street" and 1 <= fit <= possible <= 49)
    phase = "complete"
    if actual and same_elevation is True:
        report("ACTUAL_STREET code=0")
    else:
        report("NO_CANDIDATE code=3")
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
