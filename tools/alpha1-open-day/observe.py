"""One branch-scoped GitHub-hosted integrated client. No raw log or artifact output."""
import hashlib
import json
import os
from pathlib import Path
import re
import runpy
import shutil
import subprocess
import sys
import tomllib
from zipfile import ZipFile

BASE = "1fbc3dcd253a7eddbfa727769754bbc8f11e8c8a"
HERE = Path(__file__).resolve().parent
CORE = Path.cwd()
INPUTS = {
    "OpenDay.java": "4ce9598c10ecfff7cf015e0833cce666422c242be8679cdc48333eb67d6df073",
    "SunQuery.java": "b3216876927662b8e15fee1b6d78ec30a07603d40dcdb3297c5885bc9d88740f",
    "client.gradle": "aaeb48cd0150e12c531b70410ac765c46629b846db4772c8626e61fb196f8d85",
}


def require(ok, reason):
    if not ok:
        raise SystemExit(reason)


def checkout(path, sha):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=path, text=True).strip()
    require(Path(git("rev-parse", "--show-toplevel")).resolve() == path
            and git("rev-parse", "HEAD") == sha and not git("status", "--porcelain"), "Dirty or unexpected input")


FATAL = (r"(?im)\bFATAL\b|failed (?:chunk|level|world|player data) save|crash report (?:has been saved|saved|written)"
         r"|(?:couldn.t|could not|failed to|could not successfully) sav(?:e|ing)\b"
         r"|(?:error|exception) (?:when |while )?saving\b|encountered an unexpected exception|mixin apply failed"
         r"|exception in server tick loop|OutOfMemoryError|failed to write (?:chunk|level|world|player)")


def assess(log):
    save, prefix = "All dimensions are saved", "AF_OPEN "
    rows = []
    for line in log.splitlines():
        n = line.count(prefix) + line.count(save)
        require(n <= 1, "Mixed markers")
        if n:
            rows.append(line.partition(prefix)[2].strip() if prefix in line else save)
    require(log.count(save) == 1 and 16 <= len(rows) <= 28 and rows[0] == "READY"
            and rows[-2:] == [save, "CLOSED"], "Missing ordered observation, save or shutdown")
    outcomes = dict.fromkeys(("TOTAL_CAP", "SKY_CAP", "NO_FINALIST", "SPAWN_VETO",
                              "JOIN_VETO", "NO_JOIN", "NOT_ADDED", "LIVE"), 0)
    live = []
    peak = exposed = init_cancel = 0
    for i, row in enumerate(rows[1:13]):
        slot = re.fullmatch(r"SLOT (\d+) (\d+) (\d+) (\d+) (\d+) (\d+) ([A-Z_]+) ([0-7])", row)
        require(slot, "Missing slot")
        index, tick, total, sky, after, outside = map(int, slot.groups()[:6])
        state, flags = slot[7], int(slot[8])
        if not i:
            first = tick
        require(i == index and tick == first + 100 * i and tick % 100 == 0
                and 0 <= sky <= total <= 25 and 0 <= outside <= after <= 25 and state in outcomes, "Bad slot")
        full = "TOTAL_CAP" if total >= 24 else "SKY_CAP" if sky >= 6 else None
        if full or state in ("TOTAL_CAP", "SKY_CAP", "NO_FINALIST"):
            require(state == (full or "NO_FINALIST") and flags == 0, "Capacity mismatch")
        elif flags & 6 or state in ("SPAWN_VETO", "JOIN_VETO"):
            require(flags & 6 and state == ("SPAWN_VETO" if flags & 2 else "JOIN_VETO"), "Veto mismatch")
        elif state == "LIVE":
            require(1 <= outside <= 6 and outside <= after <= 24, "Admission outside cap")
            peak, exposed = max(peak, after), max(exposed, outside)
            live.append(i)
        init_cancel += flags & 1
        outcomes[state] += 1
    require(len(rows) == 16 + len(live) and rows[-3] == f"END 1111 {len(live)}", "Cohort mismatch")
    stats = dict(witnesses=0, best=0, nonadult_or_mounted=0, head_item=0, fire=0, sensitive=0,
                 lost_ticks=0, gap_ticks=0, unsuitable_ticks=0, shade_ticks=0)
    for i, row in zip(live, rows[13:-3], strict=True):
        match = re.fullmatch(r"LIGHT (\d+) (\d+) ([01]) ([01]) (\d+) ([01]) ([01]) (\d+) (\d+) (\d+) (\d+)", row)
        require(match, "Missing light trace")
        index, ticks, adult, bare, best, fire, sensitive, lost, gaps, poor, shade = map(int, match.groups())
        require(index == i and ticks == 1110 - i * 100 and best + lost + gaps + poor + shade <= ticks
                and (best == 0 or adult and bare), "Inconsistent exposure")
        stats["witnesses"] += int(best >= 210 and adult and bare and not fire and not sensitive)
        stats["best"] = max(stats["best"], best)
        stats["nonadult_or_mounted"] += 1 - adult
        stats["head_item"] += 1 - bare
        stats["fire"] += fire
        stats["sensitive"] += sensitive
        stats["lost_ticks"] += lost
        stats["gap_ticks"] += gaps
        stats["unsuitable_ticks"] += poor
        stats["shade_ticks"] += shade
    print("AF_OPEN_SUMMARY " + json.dumps(dict(outcomes=outcomes, peak_on_admission=peak,
          sky_on_admission=exposed, cancelled_init=init_cancel, exposure=stats,
          saved=1, clean_exit=1), sort_keys=True), flush=True)
    require(live and stats["witnesses"] > 0 and stats["fire"] == stats["sensitive"] == 0,
            "No qualifying protected natural population")
    print("AF_OPEN_PASS", flush=True)


def evidence(profile, game, wiring):
    wiring["check_package"](game, True)
    mods = profile / "mods"
    jar = next((game / "build/libs").glob("*.jar"))
    require(sorted(p.name for p in mods.iterdir()) == ["afterfall-day.jar", "observer.jar"]
            and (mods / "afterfall-day.jar").read_bytes() == jar.read_bytes()
            and (mods / "observer.jar").read_bytes() == (game / "build/openObserver/observer.jar").read_bytes(),
            "Expected both exact packaged inputs")
    with ZipFile(jar) as z:
        require(not any(n.startswith("dev/afreach/") for n in z.namelist()), "Observer in gameplay jar")
    with ZipFile(mods / "observer.jar") as z:
        require(not any(n.startswith("dev/afterfall/") for n in z.namelist()), "Gameplay in observer jar")
    settings = tomllib.loads((profile / "config/afterfall-common.toml").read_text())
    require(settings.get("alpha1Outbreak") is True and settings.get("preferReachableDaylight") is True,
            "Common opt-ins missing")
    world = profile / "saves/OpenDay"
    require(list(world.parent.iterdir()) == [world] and (world / "level.dat").stat().st_size > 0, "Wrong save")
    require(not any(p for pat in ("eula.txt", "crash-reports/*.txt", "hs_err_pid*")
                    for p in profile.parent.rglob(pat)), "Unexpected server file or crash")
    log = (profile / "logs/latest.log").read_text(encoding="utf-8")
    require(not re.search(FATAL, log), "Failed session or save")
    assess(log)


def main():
    require(os.getenv("RUNNER_ENVIRONMENT") == "github-hosted" and os.getenv("RUNNER_OS") == "Linux"
            and os.getenv("GITHUB_REPOSITORY") == "anjo7778/Afterfall"
            and os.getenv("GITHUB_REF") == "refs/heads/codex/ci-alpha1-checks" and
            os.getenv("GITHUB_RUN_ATTEMPT") == "1" and os.getenv("GITHUB_EVENT_NAME") == "push",
            "Hosted isolated job only")
    workspace = Path(os.environ["GITHUB_WORKSPACE"]).resolve()
    require(CORE == workspace / "core" and HERE == workspace / "suite/tools/alpha1-open-day", "Wrong layout")
    checkout(CORE, BASE)
    checkout(workspace / "suite", os.environ["GITHUB_SHA"])
    checked = CORE / "tools/alpha1-daylight-wiring/verify.py"
    require(hashlib.sha256(checked.read_bytes()).hexdigest()
            == "cd221350c26db892a64eff72f0018a35ed42e881d96aadae5a655fadc1f59c62", "Unexpected verifier")
    sys.dont_write_bytecode = True
    wiring = runpy.run_path(str(checked))  # Reuse the pinned archive checks only. Do not call its main().
    pin, run = wiring["pin"], wiring["run"]
    pin(wiring["PATCH"], "9ae5335cbdf71592e908deb5fc880f268836084e17d05bae71242dd35c3fb11f")
    pin(CORE / "gradle/wrapper/gradle-wrapper.jar", "7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172")
    require(run(CORE, "git", "rev-parse", "HEAD:gradle/wrapper/gradle-wrapper.properties").strip()
            == "23449a2b54328b514d1423812706edf212fa587b", "Gradle 9.2.1 wrapper settings")
    require(run(CORE, "javap", "-version").strip().split(".")[0] == "21", "Use JDK 21")
    root = Path(os.environ["RUNNER_TEMP"]) / "alpha1-open-day"
    root.mkdir()
    game, observer, profile = root / "game", root / "observer", root / "profile"
    game.mkdir()
    observer.mkdir()
    for name, digest in INPUTS.items():
        source = HERE.parent / "alpha1-daylight-live" / name if name == "SunQuery.java" else HERE / name
        pin(source, digest)
        shutil.copyfile(source, observer / name)
        pin(observer / name, digest)
    resources = observer / "resources"
    (resources / "META-INF").mkdir(parents=True)
    (resources / "META-INF/neoforge.mods.toml").write_text('''modLoader="javafml"
loaderVersion="[1,)"
license="GPL-3.0-only"
[[mixins]]
config="afreach.observe.json"
[[mods]]
modId="af_reach_day"
version="1.0.0"
displayName="Daylight population observer"
description="One disposable integrated session"
[[dependencies.af_reach_day]]
modId="afterfall"
type="required"
versionRange="[0,)"
ordering="AFTER"
side="CLIENT"
''')
    (resources / "afreach.observe.json").write_text(json.dumps({
        "required": True, "minVersion": "0.8", "package": "dev.afreach.mixin",
        "compatibilityLevel": "JAVA_21", "client": ["SunQuery"]
    }))
    run(CORE, "git", "archive", "--output=" + str(root / "core.tar"), "HEAD", "--", "src/main",
        "build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradle/wrapper", "LICENSE")
    run(game, "tar", "-xf", str(root / "core.tar"))
    run(game, "git", "apply", "--whitespace=error", str(wiring["PATCH"]))
    pin(game / "gradle/wrapper/gradle-wrapper.jar", "7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172")
    properties = game / "gradle/wrapper/gradle-wrapper.properties"
    require(properties.read_bytes() == (CORE / properties.relative_to(game)).read_bytes(), "Wrapper mismatch")
    with properties.open("a") as wrapper:
        wrapper.write("\ndistributionSha256Sum=72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f\n")
    with (game / "build.gradle").open("a") as build:
        build.write("\napply from: new File(projectDir.parentFile, 'observer/client.gradle')\n")
    profile.mkdir()
    (profile / "mods").mkdir()
    (profile / "config").mkdir()
    (profile / "config/afterfall-common.toml").write_text("alpha1Outbreak=true\npreferReachableDaylight=true\n")
    (profile / "options.txt").write_text(
        "version:3955\nonboardAccessibility:false\ntutorialStep:none\npauseOnLostFocus:false\n"
        "renderDistance:8\nsimulationDistance:8\nenableVsync:false\nmaxFps:30\nsoundCategory_master:0.0\n")
    os.environ.update(GRADLE_USER_HOME=str(root / "gradle-home"), LIBGL_ALWAYS_SOFTWARE="true", ALSOFT_DRIVERS="null")
    command = ["timeout", "--kill-after=30s", "24m", "xvfb-run", "-a", "-s", "-screen 0 1280x720x24",
               "bash", "gradlew", "--no-daemon", "--no-parallel", "--no-build-cache", "--no-scan",
               "--max-workers=1", "--no-configuration-cache", "--console=plain",
               "-Porg.gradle.java.installations.auto-download=false", "-Pneo_version=21.1.262",
               "-Palpha1Daylight=true", "runClient"]
    result = subprocess.run(command, cwd=game, stdin=subprocess.DEVNULL, text=True, errors="replace",
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=1500)
    console = result.stdout
    lines = [line.strip() for line in console.splitlines()]
    tasks = ("compileJava", "processResources", "jar", "compileOpenObserverJava",
             "processOpenObserverResources", "openObserverJar", "runClient")
    if result.returncode:
        for task in tasks:
            if "> Task :" + task + " FAILED" in lines:
                print("Failed task " + task)
        for key in ("deadline", "package", "second world", "selector stack", "finalization", "rejoin", "join",
                    "unloaded census", "cap", "session", "owner", "settings", "continuity", "cadence", "boundary",
                    "ambiguous", "identity", "open origin", "clock", "samples", "client owner", "disconnect"):
            if "AF_OPEN ERROR " + key in console:
                print("Failed observation " + key)
        for number in re.findall(r"(?:OpenDay|SunQuery)\.java:(\d+): error:", console)[:6]:
            print("Observer compiler error at line " + number)
        print("Client command exit", result.returncode)
        raise SystemExit("Hosted daylight client failed")
    require(console.count("BUILD SUCCESSFUL") == 1 and "BUILD FAILED" not in console
            and not re.search(FATAL, console) and all(lines.count("> Task :" + t) == 1 for t in tasks)
            and len(re.findall(r"^> Task :runClient\b", console, re.M)) == 1
            and not re.search(r"^> Task :(?:runServer|runGameTestServer|test|publish|runData)\b", console, re.M),
            "Execution or shutdown gate")
    evidence(profile, game, wiring)


if __name__ == "__main__":
    try:
        main()
    except Exception as error:
        trace = error.__traceback__
        while trace:
            if trace.tb_frame.f_code.co_filename == __file__:
                print("Observer stage line", trace.tb_lineno)
            trace = trace.tb_next
        raise SystemExit("Hosted check stopped") from None
