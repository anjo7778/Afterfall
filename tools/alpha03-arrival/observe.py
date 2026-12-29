"""Hosted QA only. Never publish game output or echo exceptions, logs, IDs or coordinates."""
import contextlib
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tomllib
from zipfile import ZipFile


CORE = "1fbc3dcd253a7eddbfa727769754bbc8f11e8c8a"
HOST_REV = "e5363d62d2d7d8f08a2d6cf4c0fc18f18c55ee20"
OBSERVER_REV = "2173862dc0e5c6073cb7ea264c1c70860797dbcc"
MANIFEST = "48ed704df022e3ce7848a72eebfd821c7db48b20977eaca16285de047640a27f"
HOST_INPUTS = {
    "src/arrivalhost/java/dev/afreach/ArrivalHost.java": "f2cb77c683fe8d14af6f8a04179663e1c4d46f4be4404bc2c3d237585f32c3d9",
    "src/arrivalcity/java/dev/afreach/ResidentStreet.java": "40c466b584d2a495c65378ea44e2e492d47d8d4ed729bcc78d0959e648d718f0",
}
OBSERVER_DIR = "tools/alpha1-arrival-observer/"
OVERLAY = "9ae5335cbdf71592e908deb5fc880f268836084e17d05bae71242dd35c3fb11f"
CHECKER = "cd221350c26db892a64eff72f0018a35ed42e881d96aadae5a655fadc1f59c62"
WRAPPER = "7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172"
DIST = "72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f"
IMPORTS = {
    "zct_cities-0.58.0.jar": (
        "zct_cities", "https://edge.forgecdn.net/files/10564/822/zct_cities-0.58.0.jar",
        "3f48a94baa2aa31646a9ff4d3a13d172a3fbc976bb45ee324ee603dc3ae70245"),
    "tacz.jar": (
        "tacz", "https://cdn.modrinth.com/data/SzzJttH8/versions/ynVt8gti/tacz-neoforge-1.21.1-1.2.0-hotfix2.jar",
        "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1"),
    "lrtactical.jar": (
        "lrtactical", "https://cdn.modrinth.com/data/AiwNM9O0/versions/8PKufdk5/lrtactical-neoforge-1.21.1-0.4.4.jar",
        "f37b58057b8041d7531587b3868f835e188b9c91fdf389f35c873fdc8884ed92"
        "ccde87970070af1162305c9352c2717d8d1f57263a92d5ed99976261b411cd9a"),
}
OUTCOMES = {"no_site", "incomplete", "handoff_rejected", "no_admissions", "zero_lane_births",
            "lane_birth_without_full_witness", "street_witness"}
TASKS = ("compileJava", "processResources", "jar", "prepareArrivalObserver",
         "compileArrivalObserverJava", "processArrivalObserverResources", "arrivalObserverJar", "runClient")


def require(condition):
    if not condition:
        raise ValueError()


def digest(path, algorithm="sha256"):
    require(path.is_file() and not path.is_symlink())
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, algorithm).hexdigest()


def pinned(path, expected):
    require(len(expected) in (64, 128))
    require(digest(path, "sha512" if len(expected) == 128 else "sha256") == expected)


def command(cwd, *args, limit=120):
    return subprocess.run(args, cwd=cwd, check=True, timeout=limit, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout


def functions(path, sha):
    pinned(path, sha)
    namespace = {"__name__": "reviewed_check", "__file__": str(path)}
    exec(compile(path.read_bytes(), str(path), "exec"), namespace)
    return namespace


def inputs():
    for key, value in {"GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
                       "RUNNER_OS": "Linux", "RUNNER_ARCH": "X64", "GITHUB_REPOSITORY": "anjo7778/Afterfall",
                       "GITHUB_REF": "refs/heads/codex/ci-alpha03-combined",
                       "GITHUB_EVENT_NAME": "push", "GITHUB_RUN_ATTEMPT": "1"}.items():
        require(os.environ.get(key) == value)
    require(sys.version_info >= (3, 11))
    pinned(Path(__file__), os.environ["QA_SHA256"])
    require(os.environ["HOST_REV"] == HOST_REV and os.environ["OBSERVER_REV"] == OBSERVER_REV)
    for repo, rev in ((core, CORE), (host, HOST_REV), (suite, OBSERVER_REV),
                      (workspace/"qa", os.environ["GITHUB_SHA"])):
        require(re.fullmatch("[0-9a-f]{40}", rev) and repo.resolve() == repo)
        require(command(repo, "git", "rev-parse", "HEAD").decode().strip() == rev)
    manifest = suite/"runner-sources.json"
    pinned(manifest, MANIFEST)
    data = json.loads(manifest.read_bytes())
    require(data["core"] == CORE and data["host"] == HOST_REV and data["overlay_sha256"] == OVERLAY)
    require(data["world"] == "zct-arrival-host" and data["archive"] == "build/arrivalObserver/observer.jar")
    java, build, evidence = (data[k] for k in ("observer_java_sha256", "observer_build_sha256",
                                               "evidence_python_sha256"))
    require(data["mod_id"] == "af_reach_day" and data["entry"] == "dev.afreach.ArrivalObserver"
            and data["source_set"] == "arrivalObserver")
    require(set(java) == (set(HOST_INPUTS) | {OBSERVER_DIR+"ArrivalHandoff.java",
                                             OBSERVER_DIR+"ArrivalObserver.java",
                                             "tools/alpha1-daylight-live/SunQuery.java"}))
    require(all(java[name] == sha for name, sha in HOST_INPUTS.items()))
    require(set(build) == {OBSERVER_DIR+name for name in ("arrival.gradle", "observer.mods.toml", "afreach.observe.json")})
    require(set(evidence) == {OBSERVER_DIR+"arrival_evidence.py", "tools/alpha1-calvale-observer/street_evidence.py"})
    require(build[OBSERVER_DIR+"arrival.gradle"] == os.environ["OBSERVER_PACKAGE_SHA256"])
    files = {}
    for name, sha in (java | build | evidence).items():
        repo = host if name in HOST_INPUTS else suite
        require(re.fullmatch("[0-9a-f]{64}", sha))
        file = repo/name
        require(file.resolve() == file and file.is_relative_to(repo) and file.name not in files)
        pinned(file, sha)
        files[file.name] = (file, sha)
    require(len(java) == 5 and len(build) == 3 and len(evidence) == 2 and len(files) == 10)
    pinned(wiring/"verify.py", CHECKER)
    pinned(wiring/"daylight-a32dc7b.patch", OVERLAY)
    pinned(core/"gradle/wrapper/gradle-wrapper.jar", WRAPPER)
    require(command(core, "git", "rev-parse", "HEAD:gradle/wrapper/gradle-wrapper.properties").strip()
            == b"23449a2b54328b514d1423812706edf212fa587b")
    return files


def verify_mod(path, mod_id):
    with ZipFile(path) as jar:
        names = jar.namelist()
        require(len(names) == len(set(names)) and jar.testzip() is None)
        meta, = [f for f in ("META-INF/neoforge.mods.toml", "META-INF/mods.toml") if f in names]
        data = tomllib.loads(jar.read(meta).decode("utf-8"))
        require([m["modId"] for m in data["mods"]] == [mod_id])
        if mod_id == "afterfall":
            require(not any(n.startswith("dev/afreach/") or n.endswith(".py") for n in names))
        if mod_id == "af_reach_day":
            require(jar.read(meta) == (observer/"observer.mods.toml").read_bytes())
            require(jar.read("afreach.observe.json") == (observer/"afreach.observe.json").read_bytes())
            require(data["mixins"] == [{"config": "afreach.observe.json"}])
            dep, = data["dependencies"][mod_id]
            require((dep["modId"], dep["type"], dep["side"]) == ("afterfall", "required", "CLIENT"))
            compiled = game/"build/classes/java/arrivalObserver"
            classes = {p.relative_to(compiled).as_posix(): p for p in compiled.rglob("*.class")}
            require(classes and set(classes) == {n for n in names if n.endswith(".class")})
            require(all(n.startswith("dev/afreach/") and p.read_bytes() == jar.read(n) for n, p in classes.items()))


def settings():
    common = tomllib.loads((client/"config/afterfall-common.toml").read_text("utf-8"))
    require(common.get("alpha1Outbreak") is True and common.get("preferReachableDaylight") is True)
    options = (client/"options.txt").read_text("utf-8").splitlines()
    for name in ("renderDistance", "simulationDistance"):
        require([line for line in options if line.startswith(name + ":")] == [name + ":8"])


def stage():
    # Gradle invokes this exactly once, after both archive tasks and before starting Minecraft.
    files = inputs()
    for name, (_, sha) in files.items():
        if not name.endswith(".py"):
            pinned(observer/name, sha)
    require(not (client/"saves").exists() and not (client/"logs/latest.log").exists())
    settings()
    functions(wiring/"verify.py", CHECKER)["check_package"](game, True)
    gameplay, = (game/"build/libs").glob("*.jar")
    result = {}
    for name, path, mod_id in (("afterfall-day.jar", gameplay, "afterfall"),
                               ("observer.jar", game/"build/arrivalObserver/observer.jar", "af_reach_day")):
        verify_mod(path, mod_id)
        result[name] = digest(path)
        require(not (mods/name).exists())
        shutil.copyfile(path, mods/name)
    for name, (mod_id, _, sha) in IMPORTS.items():
        pinned(mods/name, sha)
        verify_mod(mods/name, mod_id)
        result[name] = digest(mods/name)
    require(snapshot() == result)
    with (root/"sealed.json").open("x") as out:
        json.dump(result, out)


def snapshot():
    require({p.name for p in mods.iterdir()} == (set(IMPORTS) | {"afterfall-day.jar", "observer.jar"}))
    return {p.name: digest(p) for p in mods.iterdir()}


LAUNCH = r"""
import java.time.Duration

apply from: new File(projectDir.parentFile, 'observer/arrival.gradle')
def profile = new File(projectDir.parentFile, 'client')
runs.client.workingDirectory profile
tasks.withType(JavaExec).configureEach {
    if (name != 'runClient') return
    timeout = Duration.ofMinutes(35)
    maxHeapSize = '5G'
    doFirst {
        def allLoose = project.sourceSets.main.output + project.sourceSets.arrivalObserver.output
        classpath = classpath.minus(allLoose)
        environment 'MOD_CLASSES', ''
        if (workingDir.canonicalFile != profile.canonicalFile ||
            !Collections.disjoint(classpath.files, allLoose.files) ||
            classpath.files.any { it.isDirectory() && (new File(it,'dev/afterfall').exists() || new File(it,'dev/afreach').exists()) } ||
            allJvmArgs.any { it.startsWith('-Dafterfall.preferReachableDaylight') }) {
            throw new GradleException('Packaged arrival profile required')
        }
        def gate = new ProcessBuilder('python3','-I',System.getenv('ARRIVAL_QA'),'--stage')
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (gate.waitFor() != 0) throw new GradleException('Arrival archive gate failed')
    }
}
"""


def prepare(files):
    root.mkdir()
    for path in (game, observer, client, mods, client/"config"):
        path.mkdir()
    for name, (source, sha) in files.items():
        if not name.endswith(".py"):
            shutil.copyfile(source, observer/name)
            pinned(observer/name, sha)
    command(core, "git", "archive", "--output=" + str(root/"core.tar"), "HEAD", "--", "src/main",
            "build.gradle", "settings.gradle", "gradle.properties", "gradlew", "gradle/wrapper", "LICENSE")
    command(game, "tar", "-xf", root/"core.tar")
    command(game, "git", "apply", "--whitespace=error", wiring/"daylight-a32dc7b.patch")
    pinned(game/"gradle/wrapper/gradle-wrapper.jar", WRAPPER)
    props = game/"gradle/wrapper/gradle-wrapper.properties"
    require(props.read_bytes() == (core/"gradle/wrapper/gradle-wrapper.properties").read_bytes())
    with props.open("a") as out:
        out.write("\ndistributionSha256Sum=" + DIST + "\n")
    pinned(observer/"arrival.gradle", os.environ["OBSERVER_PACKAGE_SHA256"])
    (root/"launch.gradle").write_text(LAUNCH)
    with (game/"build.gradle").open("a") as out:
        out.write("\napply from: new File(projectDir.parentFile, 'launch.gradle')\n")
    (client/"config/afterfall-common.toml").write_text("alpha1Outbreak=true\npreferReachableDaylight=true\n")
    (client/"options.txt").write_text(
        "version:3955\nonboardAccessibility:false\ntutorialStep:none\npauseOnLostFocus:false\n"
        "renderDistance:8\nsimulationDistance:8\nenableVsync:false\nmaxFps:30\nsoundCategory_master:0.0\n")
    for name, (mod_id, url, sha) in IMPORTS.items():
        command(root, "curl", "--fail", "--silent", "--location", "--proto", "=https", "--proto-redir",
                "=https", "--max-time", "240", "-o", mods/name, url, limit=250)
        pinned(mods/name, sha)
        verify_mod(mods/name, mod_id)
    require(command(root, "javap", "-version").strip().split(b".")[0] == b"21")
    require(not (client/"saves").exists() and not (client/"logs").exists())
    settings()


def launch():
    keys = ("HOME", "JAVA_HOME", "PATH", "RUNNER_ENVIRONMENT", "RUNNER_OS", "RUNNER_ARCH", "RUNNER_TEMP",
            "GITHUB_ACTIONS", "GITHUB_REPOSITORY", "GITHUB_REF", "GITHUB_SHA", "GITHUB_EVENT_NAME",
            "GITHUB_RUN_ATTEMPT", "GITHUB_WORKSPACE", "HOST_REV", "OBSERVER_REV",
            "OBSERVER_PACKAGE_SHA256", "QA_SHA256")
    env = {key: os.environ[key] for key in keys}
    env.update(GRADLE_USER_HOME=str(root/"gradle-home"), ARRIVAL_QA=str(Path(__file__).resolve()),
               LANG="C.UTF-8", LIBGL_ALWAYS_SOFTWARE="true", ALSOFT_DRIVERS="null")
    args = ["timeout", "--kill-after=45s", "55m", "xvfb-run", "-a", "-s", "-screen 0 1280x720x24",
            "bash", "gradlew", "--no-daemon", "--no-parallel", "--no-build-cache",
            "--no-configuration-cache", "--no-scan", "--max-workers=1", "--console=plain",
            "-Palpha1Daylight=true", "-Pneo_version=21.1.262",
            "-Porg.gradle.java.installations.auto-download=false", "runClient"]
    return subprocess.run(args, cwd=game, env=env, stdin=subprocess.DEVNULL,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, check=False)


def completed(proc, log, fatal):
    require(proc.returncode == 0)
    console = proc.stdout.decode(errors="replace")
    lines = [line.strip() for line in console.splitlines()]
    for name in TASKS:
        require(lines.count("> Task :" + name) == 1)
    require(console.count("BUILD SUCCESSFUL") == 1 and "BUILD FAILED" not in console)
    require(not re.search(r"^> Task :(?:runServer|runGameTestServer|test|publish|runData)\b", console, re.M))
    require(len(re.findall(r"^> Task :runClient\b", console, re.M)) == 1)
    for text in (log, console):
        require(not re.search(fatal, text))
        require(not re.search(r"(?i)exception in server tick loop|failed to write (?:chunk|level|player|world)"
                              r"|error executing task|AF_CURB ERROR|AF_ARRIVAL REJECTED", text))
    require(not any(p for path in (game, client) for pat in ("crash-reports/*.txt", "hs_err_pid*", "eula.txt")
                    for p in path.rglob(pat)))
    world = client/"saves/zct-arrival-host"
    require(list(world.parent.iterdir()) == [world] and not world.is_symlink())
    require((world/"level.dat").stat().st_size > 0 and log.count("All dimensions are saved") == 1)
    settings()
    require(snapshot() == json.loads((root/"sealed.json").read_text()))
    return True


def observe():
    files = inputs()
    street = functions(*files["street_evidence.py"])["summarize"]
    adapter = functions(*files["arrival_evidence.py"])
    prepare(files)
    proc = launch()
    if proc.returncode:
        for item in re.findall(r"OutOfMemoryError|[A-Za-z]+\.java:\d+: error: [a-zA-Z ]+|^> Task :[a-zA-Z]+ FAILED|[a-zA-Z.-]+\.gradle' line: \d+|Arrival archive gate failed|Could not resolve|UnknownPropertyException|MissingPropertyException",proc.stdout.decode(errors="replace"),re.M)[:8]:
            print(item, file=sys.__stdout__, flush=True)
    # A deliberate no-site exit is nonzero. Always assess an available latest.log first.
    log = (client/"logs/latest.log").read_text("utf-8")
    try:
        clean = completed(proc, log, adapter["FATAL"])
    except Exception:
        clean = False
    try:
        result = adapter["assess"](log, returncode=proc.returncode, clean=clean, street_summary=street)
    except Exception as exc:
        import traceback
        context = log + "\n" + proc.stdout.decode(errors="replace")
        keys = ("AF_ARRIVAL_HOST ", "search state=FOUND", "search state=LOST", "search state=NONE",
                "result=no_site", "result=verified", "ended without a handover", "AF_ARRIVAL ", "AF_CURB ",
                "All dimensions are saved", "OutOfMemoryError", "exit value 137", "ModLoadingException",
                "NoClassDefFoundError", "ClassNotFoundException", "IllegalStateException", "NoSuchMethodError",
                "MixinApplyError", "NullPointerException", "Exception in server tick loop", "Failed to load registries")
        print(json.dumps({"exit":proc.returncode,"clean":clean,"stages":[log.count(k) for k in keys[:10]],
              "errors":[k for k in keys[10:] if k in context],
              "check":[x.lineno for x in traceback.extract_tb(exc.__traceback__) if Path(x.filename).name in
                       ("arrival_evidence.py","street_evidence.py")],
              "frames":re.findall(r"(?:ArrivalHost|ArrivalObserver|ResidentStreet|ArrivalCity|DaylightCycle)\.java:[0-9]+",context)[:6]}),file=sys.__stdout__,flush=True)
        raise
    status, passed, counts = result["status"], result["passed"], result.get("counts", {})
    require(status in OUTCOMES and type(passed) is bool and passed == (status == "street_witness"))
    require(isinstance(counts, dict) and all(re.fullmatch(r"[a-z][a-z0-9_]{0,60}", k)
                                            and type(v) is int and v >= 0 for k, v in counts.items()))
    if passed:
        require(clean and counts["scheduled_slots"] == 12 and counts["mask_cells"] == 6
                and 1 <= counts["lane_dry_protected_births"] <= counts["lane_births"] <= counts["admissions"] <= 12)
    return {"status": status, "passed": passed, "counts": counts}


if __name__ == "__main__":
    try:
        workspace = Path(os.environ["GITHUB_WORKSPACE"]).resolve()
        core, host, suite = (workspace/name for name in ("core", "host", "observer"))
        wiring = core/"tools/alpha1-daylight-wiring"
        root = Path(os.environ["RUNNER_TEMP"]).resolve()/"alpha1-arrival"
        game, observer, client = (root/name for name in ("game", "observer", "client"))
        mods = client/"mods"
        with open(os.devnull, "w") as sink, contextlib.redirect_stdout(sink), contextlib.redirect_stderr(sink):
            if sys.argv[1:] == ["--stage"]:
                stage()
                result = None
            else:
                require(len(sys.argv) == 1)
                result = observe()
    except (Exception, SystemExit):
        import traceback
        print(json.dumps({"passed":False,"steps":[x.lineno for x in traceback.extract_tb(sys.exc_info()[2]) if x.filename == __file__]}))
        sys.exit(1)
    if result is not None:
        print(json.dumps(result, separators=(",", ":"), sort_keys=True))
        sys.exit(0 if result["passed"] else 1)
