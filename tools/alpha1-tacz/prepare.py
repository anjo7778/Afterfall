"""Prepare a disposable checkout on a hosted runner. Never package this test fixture."""
import json
import os
import re
import subprocess
from pathlib import Path
from shutil import copyfile

if os.getenv("RUNNER_ENVIRONMENT") != "github-hosted" or os.getenv("GITHUB_REF") != "refs/heads/codex/ci-alpha1-checks":
    raise SystemExit("Requires the isolated hosted check branch")

trial = Path("tools/alpha1-tacz")
# Verify the exact overload in the pinned release before starting Gradle.
guard = subprocess.check_output([
    "javap", "-classpath", str(Path(os.environ["RUNNER_TEMP"]) / "tacz.jar"), "-p", "-c", "-s",
    "com.tacz.guns.entity.shooter.GunScriptGuard",
], text=True)
calls = []
for line in guard.splitlines():
    if re.match(r"^  \S+ .*\(.*\);$", line):
        method = line.split("(")[0].split()[-1]
    elif line.strip().startswith("descriptor:"):
        descriptor = line.split()[-1]
    elif ".getMainHandItem:" in line:
        calls.append(method + descriptor)
selector = re.sub(r'"\s*\+\s*"', '', (trial / "ShotEquipmentMixin.java").read_text())
if len(calls) != 1 or f'method = "{calls[0]}"' not in selector:
    raise SystemExit(f"Review the pinned equipment lookup signature: {calls}")
print("Verified one live equipment read in the selected TaCZ overload")

for java in ("ShotResponse.java", "ShotAudit.java"):
    copyfile(Path("tools/alpha1-ci") / java, trial / java)

# Count attempts before the real limiter, including any that it rejects.
source = Path("src/main/java/dev/afterfall/ZombieHearing.java")
text = source.read_text()
limiter = "if (!noises.computeIfAbsent(level, ignored -> new NoiseWindow()).admit(point, range, now)) return 0;"
if text.count(limiter) != 1:
    raise SystemExit("Review the hearing counter positions")
source.write_text(text.replace(limiter, "NpcShot.requests++;\n        " + limiter + "\n        NpcShot.searches++;"))

resources = Path("src/main/resources")
with (resources / "npcshot.mixins.json").open("x") as out:
    json.dump(dict(required=True, minVersion="0.8", package="dev.afterfall.shotprobe",
                   compatibilityLevel="JAVA_21", mixins=["ShotProbeMixin", "ShotEquipmentMixin"]), out)
with (resources / "META-INF/neoforge.mods.toml").open("a") as out:
    out.write('\n[[mixins]]\nconfig="npcshot.mixins.json"\n')
with Path("build.gradle").open("a") as out:
    out.write("\napply from: 'tools/alpha1-tacz/trial.gradle'\n")
