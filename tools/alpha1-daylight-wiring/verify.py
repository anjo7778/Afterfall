"""Public staged daylight check. Only the supervisor's hosted job may run this file."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tomllib
import xml.etree.ElementTree as ET
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
BASE = "3e3cb7c5ca9ed18d1011e082a626ac16848a4fd9"
PATCH = HERE / "daylight-a32dc7b.patch"
FIXTURE = HERE / "DaylightWiringTest.java"
CLASS = "dev.afterfall.DaylightWiringTest"
JSON = "afterfall.daylight.json"
CASES = {
    "schedulerDeclaresOneGameBusCallback", "clientLayerDeclaresOneModBusCallback",
    "absentKeysDefaultOff", "olderOutbreakProfileKeepsFirstChoice", "preferenceCannotSetMissingOutbreak",
    "disabledOutbreakStaysDisabled", "explicitFalseStaysFalse", "explicitOptInSurvivesCorrection",
}
OPTIONAL = {"dev/afterfall/" + name + ".class" for name in (
    "DaylightCycle", "DaylightAdmission", "DaylightChoice", "daylight/SunSensitivity",
    "daylight/ZombieSkin", "client/OutbreakLook", "client/OutbreakLook$Style", "client/OutbreakDetails")}


def require(value, reason):
    if not value:
        raise SystemExit(reason)


def pin(path, expected):
    require(path.is_file() and not path.is_symlink() and
            hashlib.sha256(path.read_bytes()).hexdigest() == expected, "Pin mismatch for " + path.name)


def run(directory, *args):
    result = subprocess.run(args, cwd=directory, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, errors="replace", timeout=900)
    if result.returncode:
        # Only surface fixed identifiers. Never export build logs or JUnit payloads.
        for task in ("compileJava", "processResources", "jar", "compileTestJava", "test"):
            if f"> Task :{task} FAILED" in result.stdout:
                print("Failed Gradle task " + task)
        for name in sorted(OPTIONAL | {"dev/afterfall/AfterfallConfig.class", "DaylightWiringTest.class"}):
            source = Path(name).stem + ".java"
            for line in result.stdout.splitlines():
                if source + ":" in line and ": error:" in line:
                    number = line.partition(source + ":")[2].split(":", 1)[0]
                    if number.isdecimal():
                        print(f"Compilation error in {source} line {number}")
        for case in sorted(CASES):
            if case + "() FAILED" in result.stdout:
                print("Failed " + case)
        raise SystemExit(f"{directory.name} {args[0]} failed ({result.returncode})")
    return result.stdout


def check_package(directory, enabled):
    jars = list((directory / "build/libs").glob("*.jar"))
    require(len(jars) == 1, "Expected one mod jar")
    jar = jars[0]
    classes = directory / "build/classes/java/main"
    with ZipFile(jar) as z:
        files = z.namelist()
        require(len(files) == len(set(files)) and z.testzip() is None, "Duplicate or damaged entries")
        require(not any(n.endswith(("/OutbreakDay.class", "/DaylightWiringTest.class")) for n in files),
                "Conflicting scheduler or leaked test")
        metadata = tomllib.loads(z.read("META-INF/neoforge.mods.toml").decode())
        require([mod["modId"] for mod in metadata["mods"]] == ["afterfall"], "Mod registration")
        require(metadata.get("mixins", []) == ([{"config": JSON}] if enabled else []), "Mixin registration")
        require((JSON in files) == enabled, "Daylight descriptor")
        for name in sorted(OPTIONAL | {"dev/afterfall/Afterfall.class", "dev/afterfall/AfterfallConfig.class"}):
            expected = enabled or name not in OPTIONAL
            require((name in files) == expected and (classes / name).is_file() == expected, "Wrong variant " + name)
            if expected:
                require(z.read(name) == (classes / name).read_bytes(), "Class differs from compilation " + name)
        if enabled:
            require(json.loads(z.read(JSON)) == {
                "required": True, "minVersion": "0.8", "package": "dev.afterfall.daylight",
                "compatibilityLevel": "JAVA_21", "mixins": ["SunSensitivity"], "client": ["ZombieSkin"]
            }, "Sunlight or skin mixin missing")
        # Also catch a second manual callback referenced through an invokedynamic method handle.
        references = {n for n in files if n.endswith(".class") and b"dev/afterfall/DaylightCycle" in z.read(n)}
        require(references == ({"dev/afterfall/DaylightCycle.class", "dev/afterfall/daylight/SunSensitivity.class"}
                               if enabled else set()), "Unexpected scheduler references")

    def code(name):
        return run(directory, "javap", "-p", "-c", "-classpath", str(jar), "dev.afterfall." + name)

    entry = code("Afterfall")
    for token in ("ModConfig$Type.COMMON:", "AfterfallConfig.SPEC:", "ModContainer.registerConfig:"):
        require(entry.count(token) == 1, "Common config registration " + token)
    if enabled:
        cycle = code("DaylightCycle")
        for token in ("AfterfallConfig.ALPHA1_OUTBREAK:", "Method enabled:", "DaylightAdmission.available:",
                      "DaylightChoice.forObserver:", "DaylightChoice.consider:", "DaylightChoice.finish:"):
            require(token in cycle, "Missing scheduler link " + token)
        choice = code("DaylightChoice")
        factory = choice.split(" forObserver(", 1)[-1].split("areturn", 1)[0]
        require(all(token in factory for token in ("AfterfallConfig.PREFER_REACHABLE_DAYLIGHT:",
                                                    ".get:", "ifeq", "aconst_null", "class dev/afterfall/DaylightChoice"))
                and choice.count("AfterfallConfig.PREFER_REACHABLE_DAYLIGHT:") == 1 and
                "java/lang/Boolean.getBoolean:" not in choice and "java/lang/System.getProperty:" not in choice,
                "Selector must use the saved preference")
        require("DaylightAdmission.admit:" in choice and "DaylightCycle.enabled:" in code("daylight.SunSensitivity")
                and "OutbreakLook.texture:" in code("daylight.ZombieSkin")
                and "AfterfallConfig.ALPHA1_OUTBREAK:" in code("client.OutbreakLook"), "Runtime gate missing")


def check_results(directory):
    reports = list((directory / "build/test-results/test").glob("TEST-*.xml"))
    require([p.name for p in reports] == ["TEST-" + CLASS + ".xml"], "Unexpected test scope")
    cases = ET.parse(reports[0]).findall("testcase")
    require(len(cases) == len(CASES) and {c.get("name").removesuffix("()") for c in cases} == CASES
            and all(c.get("classname") == CLASS for c in cases)
            and not any(c.find(tag) is not None for c in cases for tag in ("skipped", "error", "failure")),
            "Missing, repeated or unsuccessful daylight checks")


def main():
    require(os.getenv("RUNNER_ENVIRONMENT") == "github-hosted" and os.getenv("RUNNER_OS") == "Linux"
            and os.getenv("GITHUB_REPOSITORY") == "anjo7778/Afterfall"
            and os.getenv("GITHUB_REF") == "refs/heads/codex/ci-alpha03-combined", "Hosted combined job only")
    workspace = Path(os.environ["GITHUB_WORKSPACE"]).resolve()
    core = workspace / "core"
    require(core == Path.cwd() and HERE == workspace / "suite/tools/alpha1-daylight-wiring", "Checkout layout")
    require(run(core, "git", "rev-parse", "HEAD").strip() == BASE and not run(core, "git", "status", "--porcelain"),
            "Use a separate clean public base checkout")
    require(run(core, "git", "rev-parse", "HEAD:gradle/wrapper/gradle-wrapper.properties").strip()
            == "23449a2b54328b514d1423812706edf212fa587b", "Gradle 9.2.1 wrapper settings")
    require(run(core, "javap", "-version").strip().split(".")[0] == "21", "Use JDK 21")
    pin(PATCH, "9ae5335cbdf71592e908deb5fc880f268836084e17d05bae71242dd35c3fb11f")
    pin(FIXTURE, "90d474912c80a9eabc33ea9ad3aaf160a85de3211215ebbbb46b78a2413c5ee1")
    pin(core / "gradle/wrapper/gradle-wrapper.jar", "7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172")
    root = Path(os.environ["RUNNER_TEMP"]) / "alpha1-daylight-wiring"
    root.mkdir()
    os.environ["GRADLE_USER_HOME"] = str(root / "gradle-home")
    tracked = run(core, "git", "ls-files", "-z").rstrip("\0").split("\0")
    for enabled in (False, True):
        dest = root / ("opt-in" if enabled else "bare")
        dest.mkdir()
        for path in tracked:
            require((core / path).is_file() and not (core / path).is_symlink(), "Unsupported base input")
            (dest / path).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(core / path, dest / path)
        run(dest, "git", "apply", "--whitespace=error", str(PATCH))
        with (dest / "gradle/wrapper/gradle-wrapper.properties").open("a") as props:
            props.write("\ndistributionSha256Sum=72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f\n")
        tasks = ["compileJava", "jar"]
        args = ["jar"]
        if enabled:
            shutil.copyfile(FIXTURE, dest / "src/test/java/dev/afterfall" / FIXTURE.name)
            tasks += ["compileTestJava", "test"]
            args = ["-Palpha1Daylight=true", "jar", "test", "--tests", CLASS]
        print(f"Staging {BASE} {dest.name}", flush=True)
        log = run(dest, "bash", "gradlew", "--no-daemon", "--no-build-cache", "--no-configuration-cache",
                  "--max-workers=1", "--console=plain", "-Pneo_version=21.1.262", *args)
        lines = [line.strip() for line in log.splitlines()]
        require("BUILD SUCCESSFUL" in log and all(lines.count("> Task :" + t) == 1 for t in tasks),
                "Each required task must execute exactly once")
        check_package(dest, enabled)
        if enabled:
            check_results(dest)
        print(f"AF_DAYLIGHT {dest.name} passed, package={int(enabled)} checks={len(CASES) if enabled else 0}", flush=True)


if __name__ == "__main__":
    main()
