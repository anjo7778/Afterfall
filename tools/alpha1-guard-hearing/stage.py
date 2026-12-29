"""Only for a fresh public single-player checkout on the supervisor's GitHub-hosted integration job."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess

HERE = Path(__file__).resolve().parent
CORE = Path.cwd().resolve()
if (os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted"
        or os.environ.get("GITHUB_REPOSITORY") != "anjo7778/Afterfall"
        or os.environ.get("GITHUB_REF") != "refs/heads/codex/ci-alpha1-checks"
        or CORE != Path(os.environ["GITHUB_WORKSPACE"]).resolve() / "core"):
    raise SystemExit("Expected an isolated public combined checkout")
RUNNER = Path(os.environ["RUNNER_TEMP"]).resolve()
SUITE = RUNNER / "guard-hearing-source"
PHASE1 = CORE.parent / "phase1"
PHASE5 = CORE.parent / "phase5"


def checkout(root, commit):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=root, text=True).strip()
    if (Path(git("rev-parse", "--show-toplevel")).resolve() != root or git("rev-parse", "HEAD") != commit
            or git("status", "--porcelain")):
        raise SystemExit("Unexpected checkout " + root.name)


def digest(path, expected):
    if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        raise SystemExit("Changed dependency " + path.name)


def blob(path, expected):
    if subprocess.check_output(["git", "hash-object", "--no-filters", str(path)], text=True).strip() != expected:
        raise SystemExit("Changed public source " + path.name)


def observe(path, anchor, statement):
    text = path.read_text()
    if text.count(anchor) != 1:
        raise SystemExit("Review instrumentation in " + path.name)
    path.write_text(text.replace(anchor, anchor + "\n" + statement))


checkout(CORE, "ffcba550dd00ccc6fbb6271c71daa86fbe42cd16")
checkout(PHASE1, "ab57a312be174541daf407e1e9bf06216be4f534")
checkout(PHASE5, "ff19bf357710a5dae41edd27e60d661f8f22bf5d")
patch = HERE / "tacz-stage-only-ffcba55.patch"
digest(patch, "194b36314df80cbad8937cc3351da7b81f7afaa0513b541c917c1ee33052808b")
digest(RUNNER / "tacz.jar", "b7e1ce718ae38d62fa20d50708038265128350c1f9b363c21ca084613c8d6ce1")
digest(CORE / "gradle/wrapper/gradle-wrapper.jar", "7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172")
inputs = {
    PHASE1 / "tools/alpha1-guard-api/SoldierFire.java": "b11914a06e62ddcc986e3b71b5cd51701e0c2e60",
    PHASE5 / "src/alpha5/guard/dev/afterfall/GuardWeapon.java": "0b1d39da01d66d27c953179c1f15d432d8df63f1",
    PHASE5 / "src/alpha5/guardprepared/dev/afterfall/PreparedGuns.java": "e24b27336f6a877dffa013d1b16d1815ad451958",
    PHASE5 / "src/alpha5/guardtacz/dev/afterfall/TaczGuardWeapon.java": "7e6026325001f8f85cf0a538f294e793ec97e083",
    PHASE5 / "src/alpha5/keptcheck/dev/afterfall/KeptReloadWeapon.java": "b68a67206a5f9572f530a44cb356550eb2cb957a",
}
for source, pin in inputs.items():
    blob(source, pin)
SUITE.mkdir()
for source in [*inputs, HERE / "GuardPaidHearing.java"]:
    shutil.copyfile(source, SUITE / source.name)
shutil.copyfile(HERE / "client.gradle", SUITE / "client.gradle")

# Apply once only to the disposable test tree. The pinned patch owns the one paid post and metadata.
subprocess.run(["git", "apply", "--whitespace=error", str(patch)], check=True)
java = CORE / "src/main/java/dev/afterfall"
for name, pin in {
    "Responder": "29a3e47badaf29460a43f8de87dbf830a4411cba",
    "NoiseWindow": "a91bb4b42b9b67053832030403400f8cbb059c81",
    "NativeHearing": "2532632200a6f2feb11c21cd2d48f7141dfbaef6",
    "PaidNoise": "7f5eb048cb00c0e9a33c3c8311fbbae3b2e82560",
    "Investigation": "b2510164ddda38c1c1a3c79037b973423c459843",
    "shotprobe/InvestigationMixin": "9cc37cec6326a658a33356c92dc276c949dd6103",
    "shotprobe/PaidPostMixin": "fa4d82c6d39c7535030eecd8b16d139938ee2680",
}.items():
    blob(java / (name + ".java"), pin)

# Observe entry, before the rate limiter. No second hearing handler, event creation, path or sound.
observe(java / "PaidNoise.java",
        "public static void capture(GunFirePostEvent post, int distance, boolean quiet) {",
        "        GuardPaidHearing.capture(post);")
observe(java / "NativeHearing.java",
        "static void report(ServerLevel level, Vec3 point, Cue cue, int limit) {",
        "        GuardPaidHearing.report(level, point, cue, limit);")
observe(java / "NativeHearing.java",
        "active.put(mob, new Search(point, nav.getPath(), now + lifetime.get()));",
        "                GuardPaidHearing.routed(mob);")
observe(java / "ZombieHearing.java", "static int investigate(ServerLevel level, Vec3 point, int range) {",
        "        GuardPaidHearing.oldDispatch();")
with (CORE / "gradle/wrapper/gradle-wrapper.properties").open("a") as wrapper:
    wrapper.write("\ndistributionSha256Sum=72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f\n")
with (CORE / "build.gradle").open("a") as build:
    build.write("\napply from: new File(System.getenv('RUNNER_TEMP'), 'guard-hearing-source/client.gradle')\n")
