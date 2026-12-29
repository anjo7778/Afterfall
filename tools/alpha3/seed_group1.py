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
import time

SEED = 1014
ROAD_INIT = "src/arrivalroad/arrival-road.init.gradle"
ROAD = "AF_ROAD"
KINDS = ("land", "roof", "small", "unsure", "narrow", "road", "wide")
RESOURCE = r"[a-z0-9_.-]+:[a-z0-9_./-]+"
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
    global phase, why, road
    require(os.environ["RUNNER_ENVIRONMENT"] == "github-hosted" and os.environ["GITHUB_ACTIONS"] == "true")
    require(os.environ["GITHUB_REPOSITORY"] == "anjo7778/Afterfall" and os.environ["GITHUB_RUN_ATTEMPT"] == "1")
    require(os.environ["GITHUB_REF"] == "refs/heads/codex/ci-alpha3-zct" and os.environ["GITHUB_EVENT_NAME"] == "push")
    require(len(sys.argv) == 1 and sys.version_info >= (3, 11))
    Path("build").mkdir()
    phase = "fixture_checks"
    # The three shell files are read as test data only.
    for suite in ("test_arrival_seed.py", "test_arrival_why.py", "test_arrival_road.py"):
        tests = checked(sys.executable, "-I", "-B", "-m", "unittest", "discover", "-s", "tools/alpha3",
                        "-p", suite, seconds=30)
        require(re.search(rb"Ran 4 tests in [^\n]+\n\nOK\s*\Z", tests))
    phase = "reasons_check"
    classes = Path("build/why-check")
    classes.mkdir()
    checked("javac", "--release", "21", "-Xlint:all", "-d", classes,
            "src/arrivalcity/java/dev/afreach/ResidentStreet.java",
            "src/arrivalwhy/java/dev/afreach/StreetReasons.java",
            "src/arrivalwhy/check/dev/afreach/StreetReasonsCheck.java",
            "src/arrivalroad/java/dev/afreach/RoadShape.java",
            "src/arrivalroad/check/dev/afreach/RoadShapeCheck.java", seconds=120)
    result = checked("java", "-Xmx256m", "-cp", classes, "dev.afreach.StreetReasonsCheck", seconds=60)
    require(result.strip() == b"STREET REASONS CHECK: PASSED, 63 checks")
    phase = "road_check"
    result = checked("java", "-Xmx256m", "-cp", classes, "dev.afreach.RoadShapeCheck", seconds=120)
    passed = re.fullmatch(rb"ROAD SHAPE CHECK: PASSED, ([1-9][0-9]{2}) checks", result.strip())
    require(passed and int(passed[1]) == 159)
    phase = "diagnostic_checks"
    require(failed_stage(124) == "timeout_124" and failed_stage(137) == "exit_137")
    require(memory_delta([1, 1, 5, 3], [1, 1, 7, 4]) == {"oom": 2, "oom_kill": 1})
    require(memory_delta([1, 1, 5, 3], [1, 2, 7, 4])["oom_kill"] is None)
    sample = "AF_SEED start seed=1014\nAF_SEED arrival seed=1014 radius=3\n"
    _, counts, radius = markers(sample)
    require(observed_stage(sample) == "arrival" and counts["saves"] == 0 and radius == 3)
    require(observed_stage(sample + "All dimensions are saved") == "saved")
    phase = "prepare"
    tools = Path("tools/alpha3").resolve()
    sys.path.insert(0, str(tools))
    try:
        why = importlib.import_module("arrival_why")
        road = importlib.import_module("arrival_road")
    finally:
        sys.path.pop(0)
    require(Path(why.__file__).resolve() == tools/"arrival_why.py" and why.RULES == RULES)
    require(Path(why.arrival_seed_check.__file__).resolve() == tools/"arrival_seed_check.py")
    judge = why.arrival_seed_check.judge
    require(callable(judge) and callable(why.explain))
    original = Path("src/arrivalseed/java/dev/afreach/SeedPreflight.java")
    require(Path(road.__file__).resolve() == tools/"arrival_road.py" and road.KINDS == KINDS)
    require(road.arrival_why is why and road.arrival_seed_check is why.arrival_seed_check)
    check_geometry_parser()
    phase = "prepare"
    fixture = Path("build/arrivalRoad/java/dev/afreach/SeedPreflight.java")
    require(not fixture.exists() and road.main(["prepare"]) == 0)
    base = original.read_text(encoding="utf-8")
    generated = fixture.read_text(encoding="utf-8")
    require(generated == road.derived(base) and generated.count(road.AFTER) == 1)
    require(generated.replace(road.AFTER, why.BEFORE) == base)
    # Both observers wrap the same transition. Use one generated class and one replacement init.
    head, observation, tail, close = why.AFTER.splitlines(keepends=True)
    block = road.AFTER.splitlines(keepends=True)
    require(block[0] == head and block[-2:] == [tail, close] and WHY in observation)
    combined = head + observation + "".join(block[1:])
    source = generated.replace(road.AFTER, combined)
    require(source.count(WHY) == source.count(ROAD) == 1)
    require(source.replace(observation, "") == generated and source.replace(combined, why.AFTER) == why.derived(base))
    reasons = Path("src/arrivalwhy/java/dev/afreach/StreetReasons.java")
    staged = fixture.with_name(reasons.name)
    require(not staged.exists())
    shutil.copyfile(reasons, staged)
    require(staged.read_bytes() == reasons.read_bytes())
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
    print(f"AF3_GROUP1 READY checks=12 reasons=63 road={int(passed[1])} imports=3", flush=True)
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


def number(value, low=0, high=9999):
    require(re.fullmatch(r"0|[1-9][0-9]{0,3}", value))
    n = int(value)
    require(low <= n <= high)
    return n


def section_width(bands):
    if bands == "mixed":
        return None
    parts = bands.split(",")
    require(1 <= len(parts) <= 12 and bands <= ",".join(reversed(parts)))
    heights, width, previous = [], 0, None
    for part in parts:
        match = re.fullmatch(rf"({RESOURCE})\^([0-9]+)\*([0-9]+)", part)
        require(match)
        height = number(match[2], 0, 154)
        require(previous != (match[1], height) and (not heights or abs(height - heights[-1]) <= 1))
        heights.append(height)
        previous = match[1], height
        width += number(match[3], 1, 155)
    require(min(heights) == 0 and width <= 155)
    return width


def screened_geometry(log):
    global phase
    phase = "road_order"
    lines = log.splitlines()
    indices = [i for i, line in enumerate(lines) if ROAD in line]
    if not indices:
        return None
    before, = (i for i, line in enumerate(lines) if WHY in line)
    after, = (i for i, line in enumerate(lines) if "AF_SEED result=" in line)
    require(before < indices[0] <= indices[-1] < after and log.count(ROAD) == len(indices))
    require(all(re.search(r"(?:^|\s)AF_ROAD ", lines[i]) for i in indices))
    payload = [lines[i].partition(ROAD + " ")[2] for i in indices]
    if payload == ["unloaded"] or "done" not in payload:
        return None
    phase = "road_checker"
    rows = road.measure(log)
    require(rows is not None)
    ordered = []

    def accept(tag, row, keys):
        require(tuple(row) == keys)
        ordered.append(tag + " " + " ".join(f"{key}={row[key]}" for key in keys))

    phase = "road_sums"
    sums, = rows["sums"]
    rings = ("ring_road", "ring_level", "ring_shared")
    accept("sums", sums, ("columns", *KINDS, *rings, "player_on", "player_block"))
    radii = [x*x + z*z for x in range(-45, 46) for z in range(-45, 46) if x*x + z*z <= 45**2]
    counts = {key: number(sums[key]) for key in ("columns", *KINDS, *rings)}
    require(counts["columns"] == len(radii) == sum(counts[k] for k in KINDS))
    require(counts["ring_road"] <= min(counts["road"], sum(r >= 28**2 for r in radii)))
    require(counts["road"] - counts["ring_road"] <= sum(r < 28**2 for r in radii))
    require(max(counts["ring_level"], counts["ring_shared"]) <= counts["ring_road"])
    shape = sums["player_on"]
    require(shape in KINDS and counts[shape] > 0 and re.fullmatch(RESOURCE, sums["player_block"]))

    phase = "road_structures"
    names = []
    for row in rows["structure"]:
        accept("structure", row, ("name", "chunks"))
        require(re.fullmatch(r"zct_cities:[a-z0-9_./-]+", row["name"]))
        names.append(row["name"])
        number(row["chunks"], 1, 49)
    require(names and names == sorted(set(names)))

    phase = "road_materials"
    materials = {}
    require(1 <= len(rows["material"]) <= 16)
    for i, row in enumerate(rows["material"]):
        accept("material", row, ("name", "columns", *KINDS))
        name = row["name"]
        require(name not in materials and (name == "others" if i == 15 else re.fullmatch(RESOURCE, name)))
        parts = {k: number(row[k]) for k in KINDS}
        require(number(row["columns"], 1) == sum(parts.values()))
        materials[name] = parts
    top = list(materials)[:15]
    require(top == sorted(top, key=lambda n: (-sum(materials[n].values()), n)))
    require(all(sum(m[k] for m in materials.values()) == counts[k] for k in KINDS))
    player = materials.get(sums["player_block"], materials.get("others"))
    require(player is not None and player[shape] > 0)

    phase = "road_sections"
    totals, sections = rows["total"], iter(rows["section"])
    kinds = [k for k in KINDS[3:] if counts[k]]
    profiles = {}
    for k, total in zip(kinds, totals, strict=True):
        accept("total", total, ("kind", "runs", "different"))
        require(total["kind"] == k)
        runs = number(total["runs"], 1, counts[k])
        different = number(total["different"], 1, runs)
        seen, samples, left, limit = set(), [], runs, runs
        for _ in range(min(5, different)):
            row = next(sections, None)
            require(row is not None)
            accept("section", row, ("kind", "runs", "slant", "bands"))
            key = row["slant"], row["bands"]
            require(row["kind"] == k and key not in seen and key[0] in ("true", "false"))
            seen.add(key)
            limit = number(row["runs"], 1, limit)
            left -= limit
            samples.append(dict(runs=limit, diagonal=key[0] == "true", width_cells=section_width(key[1])))
        missing = different - len(samples)
        require(missing <= left <= missing * limit)
        profiles[k] = dict(runs=runs, different=different, top=samples)
    require(next(sections, None) is None and payload == ordered + ["done"])
    # Reconstruct the entire record privately. Export fixed keys, counts and the allowlisted shape only.
    return dict(counts, player_shape=shape, structures=len(names), named_materials=len(top),
                other_columns=sum(materials.get("others", {}).values()), sections=profiles)


def check_geometry_parser():
    # Hosted, in memory, before imports or a seed claim. No launch or game data.
    count = sum(x*x + z*z <= 45**2 for x in range(-45, 46) for z in range(-45, 46))
    split = f"land={count - 9} roof=0 small=0 unsure=0 narrow=0 road=9 wide=0"
    record = "\n".join((
        WHY,
        f"{ROAD} sums columns={count} {split} ring_road=9 ring_level=8 ring_shared=3 player_on=land player_block=test:a",
        f"{ROAD} structure name=zct_cities:example chunks=1",
        f"{ROAD} material name=test:a columns={count - 9} land={count - 9} roof=0 small=0 unsure=0 narrow=0 road=0 wide=0",
        f"{ROAD} material name=test:b columns=9 land=0 roof=0 small=0 unsure=0 narrow=0 road=9 wide=0",
        f"{ROAD} total kind=road runs=1 different=1",
        f"{ROAD} section kind=road runs=1 slant=false bands=test:b^0*9",
        f"{ROAD} done",
        "AF_SEED result=measured",
    ))
    parsed = screened_geometry(record)
    require(parsed["sections"]["road"]["top"][0]["width_cells"] == 9)
    require(screened_geometry(record.replace(ROAD + " done\n", "")) is None)
    for bad in ("ring_shared=10", "ring_shared=3 ring_shared=3"):
        try:
            screened_geometry(record.replace("ring_shared=3", bad))
        except ValueError:
            continue
        raise AssertionError()


def markers(log):
    marker = "AF_SEED "
    rows = [s.partition(marker)[2].strip() for s in log.splitlines() if marker in s]
    save = "All dimensions are saved"
    counts = {
        "markers": log.count("AF_SEED") - log.count(WHY), "why": log.count(WHY),
        "rows": len(rows), "saves": log.count(save), "road": log.count(ROAD),
        "road_done": log.count("AF_ROAD done"),
        **{name: log.count(marker + name) for name in ("start", "arrival", "result", "done")},
        **{key: log.count(marker + "result=" + key) for key in ("measured", "no_city", "incomplete")},
    }
    radius = None
    # Observe only a unique bounded numeric radius, even when another gate fails first.
    arrivals = [r for r in rows if r.startswith("arrival ")]
    if len(arrivals) == 1:
        values = re.findall(r"(?:^| )radius=([^ ]*)", arrivals[0])
        if len(values) == 1 and re.fullmatch(r"-?[0-9]{1,10}", values[0]):
            value = int(values[0])
            if -(2**31) <= value < 2**31:
                radius = value
    return rows, counts, radius


def bounded(counts):
    return {key: min(9999, n) for key, n in counts.items()}


def evidence(log, seed, judge):
    global phase
    phase = "evidence_counts"
    marker, save = "AF_SEED ", "All dimensions are saved"
    rows, counts, radius = markers(log)
    diagnostics.update(counts=bounded(counts), radius=radius)
    require(len(rows) == counts["markers"] == 4 and log.count(WHY) <= 1)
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
        require(kind == "none" and ROAD not in log)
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
    geometry = screened_geometry(log)
    if geometry is None:
        return "incomplete", fit, possible, int(actual == "true"), same_elevation, None
    diagnostics["geometry"] = geometry
    return kind, fit, possible, int(actual == "true"), same_elevation, counters


def memory_events():
    # Read only this runner process's cgroup v2. Never substitute machine-wide counters.
    try:
        group, = (s[3:] for s in Path("/proc/self/cgroup").read_text().splitlines() if s.startswith("0::"))
        if not group.startswith("/") or ".." in Path(group).parts:
            return None
        directory = Path("/sys/fs/cgroup") / group.lstrip("/")
        if str(os.getpid()) not in (directory/"cgroup.procs").read_text().splitlines():
            return None
        events = directory/"memory.events"
        data = dict(line.split() for line in events.read_text().splitlines())
        stat = events.stat()
        return [stat.st_dev, stat.st_ino, int(data["oom"]), int(data["oom_kill"])]
    except (OSError, ValueError, KeyError):
        return None


def memory_delta(first, last):
    if first and last and first[:2] == last[:2] and last[2] >= first[2] and last[3] >= first[3]:
        return {"oom": last[2] - first[2], "oom_kill": last[3] - first[3]}
    return {"oom": None, "oom_kill": None}


def read_diagnostic(path):
    # Screen partial output even after a forced stop. Truncation is never accepted as success evidence.
    try:
        if path.is_symlink() or not path.is_file():
            return "", "missing"
        size = 8 * 1024 * 1024
        with path.open("rb") as stream:
            data = stream.read(2 * size + 1)
            if len(data) > 2 * size:
                stream.seek(-size, os.SEEK_END)
                return (data[:size] + b"\n" + stream.read(size)).decode(errors="replace"), "partial"
        return data.decode(errors="replace"), "read"
    except OSError:
        return "", "unreadable"


def observed_stage(text):
    steps = (
        ("gradle", r"Welcome to Gradle|Gradle Daemon|^> Task :"),
        ("dependencies", r"^> Task :(?:neoForm|download|createMinecraft|cacheVersion|resolve)"),
        ("compile", r"^> Task :compileJava\b"),
        ("client_task", r"^> Task :runClient\b"),
        ("loader", r"ModLauncher running|NeoForge mod loading|Loading Minecraft"),
        ("start", r"AF_SEED start "),
        ("world", r"Starting integrated minecraft server|Preparing start region|Preparing spawn area"),
        ("arrival", r"AF_SEED arrival "),
        ("reasons", r"AF_SEED_WHY "),
        ("road", r"AF_ROAD "),
        ("road_done", r"AF_ROAD done\b"),
        ("result", r"AF_SEED result="),
        ("saved", r"All dimensions are saved"),
        ("done", r"AF_SEED done "),
    )
    return next((name for name, pattern in reversed(steps) if re.search(pattern, text, re.M)), "unknown")


def observe(claim, start, before, status):
    after = memory_events()
    elapsed = None if start is None else max(0, int(time.monotonic() - start))
    console, console_state = read_diagnostic(claim/"console")
    log, log_state = read_diagnostic(ROOT/"logs/latest.log")
    _, counts, radius = markers(log)
    _, console_counts, console_radius = markers(console)
    both = console + "\n" + log
    timeout_at = re.search(r"AF_SEED timed out at (TITLE|ARRIVING|NEAR|LOADING|SEARCHING|ENDED|DONE)\b", both)
    level = ROOT/"saves"/f"zct-seed-{SEED}"/"level.dat"
    try:
        level_data = level.is_file() and not level.is_symlink() and level.stat().st_size > 0
    except OSError:
        level_data = None
    diagnostics.update(
        client_exit=status, elapsed_s=elapsed, cgroup_delta=memory_delta(before, after),
        progress=observed_stage(both), fixture_timeout=timeout_at[1] if timeout_at else None,
        term_sent="timeout: sending signal TERM" in console, kill_sent="timeout: sending signal KILL" in console,
        nested_exit_137=bool(re.search(r"non-zero exit value 137\b|exit code 137\b", console, re.I)),
        daemon_lost="daemon disappeared" in console.lower(),
        jvm_oom="OutOfMemoryError" in both, gradle_timeout=bool(re.search(
            r"(?i)task .?:runClient.?.{0,80}timed out|timeout has been exceeded|execution time limit", console)),
        game_log=log_state, console=console_state, counts=bounded(counts), radius=radius,
        console_counts=bounded(console_counts), console_radius=console_radius,
        save_marked=counts["saves"] == 1, level_data=level_data,
        save_error=bool(re.search(SAVE_ERROR, both, re.I)),
        counts_capped=max(*counts.values(), *console_counts.values()) > 9999,
    )


SAVE_ERROR = (r"(?:failed to|could not|couldn.t) (?:save|write (?:chunk|level|world|player))|"
              r"(?:error|exception) (?:when |while )?saving|failed (?:chunk|level|world|player data) save")


def failed_stage(status):
    if status == 124:
        return "timeout_124"
    if status == 137:
        return "exit_137"
    if status == -9:
        return "signal_9"
    return "client"


def outer_failure(status):
    # Called only by the surviving job shell when the whole Python runner timed out or was killed.
    # Load numeric timing data only. This function has no client or Gradle entry point.
    global current, phase, diagnostics
    require(status in (124, 137) and os.environ["RUNNER_ENVIRONMENT"] == "github-hosted")
    claim = Path(f"build/attempt-{SEED}")
    current = SEED if claim.is_dir() else 0
    phase = "runner_timeout_124" if status == 124 else "runner_exit_137"
    diagnostics = {"runner_exit": status}
    start = before = None
    try:
        values = json.loads((claim/"timing").read_text())
        if type(values[0]) in (int, float) and 0 <= values[0] <= time.monotonic():
            start = values[0]
        if isinstance(values[1], list) and len(values[1]) == 4 and all(type(n) is int and n >= 0 for n in values[1]):
            before = values[1]
    except (OSError, ValueError, TypeError, KeyError, IndexError):
        pass
    observe(claim, start, before, None)
    report("FAILED code=1")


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
    # Allow setup and compilation headroom. The original 11-minute client and 9-minute fixture limits still apply.
    command = ["timeout", "--verbose", "--kill-after=20s", "21m", "xvfb-run", "-a", "bash", "./gradlew",
               "-I", INIT, "-I", ROAD_INIT, "-Pneo_version=21.1.262", f"-ParrivalSeed={seed}", "--no-daemon",
               "--no-configuration-cache", "--no-build-cache", "--no-parallel", "--no-scan",
               "--max-workers=1", "--console=plain", "-Porg.gradle.java.installations.auto-download=false",
               "runClient"]
    start, before = time.monotonic(), memory_events()
    (claim/"timing").write_text(json.dumps([start, before]), encoding="ascii")
    status = None
    try:
        with (claim/"console").open("xb") as output:
            status = subprocess.run(command, stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT).returncode
    finally:
        observe(claim, start, before, status)
    if status:
        phase = failed_stage(status)
        if phase == "client":
            if diagnostics["fixture_timeout"]:
                phase = "fixture_timeout"
            elif diagnostics["gradle_timeout"]:
                phase = "gradle_timeout"
            elif ":compileJava FAILED" in read_diagnostic(claim/"console")[0]:
                phase = "compile"
        raise ValueError()
    phase = "memory"
    require(not diagnostics["jvm_oom"] and not any(diagnostics["cgroup_delta"].values()))
    phase = "build"
    console = (claim/"console").read_bytes().decode(errors="replace")
    require(re.findall(r"^> Task :runClient\b(.*)$", console, re.M) == [""])
    require(console.count("BUILD SUCCESSFUL") == 1 and "BUILD FAILED" not in console)
    require(not re.search(r"^> Task :(runServer|runGameTestServer|runData|test|publish|build)\b", console, re.M))
    require(len(re.findall(r"^> Task :compileJava\s*$", console, re.M)) == 1)
    phase = "compiled_fixture"
    compiled = Path("build/classes/java/main/dev/afreach")
    require(all((compiled/(c + ".class")).is_file() for c in ("StreetReasons", "RoadShape", "RoadLand")))
    require(not any((compiled/(c + ".class")).exists() for c in ("StreetReasonsCheck", "RoadShapeCheck")))
    bytecode = (compiled/"SeedPreflight.class").read_bytes()
    require(b"AF_SEED_WHY" in bytecode and b"AF_ROAD" in bytecode)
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
                          r"encountered an unexpected exception|OutOfMemoryError|mixin apply failed|" + SAVE_ERROR,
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
            if code in (markers.__code__, evidence.__code__, screened_counters.__code__, screened_geometry.__code__,
                        section_width.__code__, number.__code__):
                lines["runner"].append(frame.tb_lineno)
            elif Path(code.co_filename).name in ("arrival_seed_check.py", "arrival_why.py", "arrival_road.py"):
                lines["checker"].append(frame.tb_lineno)
            frame = frame.tb_next
    allowed = (ValueError, KeyError, IndexError, TypeError, AttributeError, UnicodeDecodeError,
               OverflowError, RuntimeError, AssertionError, SystemExit, PermissionError, OSError,
               FileNotFoundError, FileExistsError, NotADirectoryError, IsADirectoryError,
               subprocess.CalledProcessError, subprocess.TimeoutExpired, re.error)
    name = None if exc is None else type(exc).__name__ if type(exc) in allowed else "Other"
    if "runner_exit" not in diagnostics:
        diagnostics["runner_elapsed_s"] = int(time.monotonic() - runner_start)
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
        # A strict no-city negative leaves both diagnostics incomplete.
        phase = "no_city_no_counters" if kind == "no_city" else "incomplete"
        report("INCOMPLETE code=2")
        return 2
    require(kind in ("none", "street") and actual in (0, 1) and counters is not None and "geometry" in diagnostics)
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
    runner_start = time.monotonic()
    current, phase = 0, "preflight"
    diagnostics = {"radius": None, "counts": {}}
    try:
        result = main()
    except (Exception, SystemExit) as exc:
        report("FAILED code=1", exc)
        result = 1
    sys.exit(result)
