"""Assemble only the public native hearing trial in an ephemeral GitHub-hosted checkout."""
import json
import os
from pathlib import Path

if (os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted"
        or os.environ.get("GITHUB_REF") != "refs/heads/codex/ci-alpha1-checks"):
    raise SystemExit("Wrong profile")

main = Path("src/main/java/dev/afterfall")
trial = Path("tools/alpha1-native")
resources = Path("src/main/resources")


def edit(path, old, new):
    body = path.read_text()
    if body.count(old) != 1:
        raise SystemExit(f"Review {path.name} before enabling this trial")
    path.write_text(body.replace(old, new))


edit(main / "Afterfall.java", "ZombieHearing::onNoise);", """NativeHearing::noise);
        NeoForge.EVENT_BUS.addListener(NativeHearing::tick);
        NeoForge.EVENT_BUS.addListener(NativeHearing::leave);""")
edit(main / "AfterfallConfig.java", "SPEC = builder.build();",
     "NativeHearing.configure(builder);\n        SPEC = builder.build();")
for method in ("busy", "eligible"):
    edit(main / "ZombieHearing.java", f"private static boolean {method}(", f"static boolean {method}(")

# Count requests before throttling, and accepted and expired paths separately.
engine = trial / "NativeHearing.java"
if os.environ.get("MODE") == "-PhiddenOnly":
    # One matched comparison witness runs a819537's departure code, only in this disposable profile.
    edit(engine, "if (active.remove(mob) != null) {", """if (HiddenProof.legacy(mob)) {
                if (active.remove(mob) != null) ((Investigation) mob.getNavigation()).afterfall$release();
                next.remove(mob);
                return;
            }
            if (active.remove(mob) != null) {""")
edit(engine, "if (level.isRainingAt(origin))", "NativeCheck.report(cue); FootProof.reported(cue, point);\n        if (level.isRainingAt(origin))")
edit(engine, "active.put(mob,", "NativeCheck.routed(mob);\n                active.put(mob,")
edit(engine, "nav.stop();", "NativeCheck.expired(zombie);\n                nav.stop();")

edit(engine, "if (!walker.onGround()", "FootProof.sample(walker, false, false, 0);\n        if (!walker.onGround()")
edit(engine, "if (distance >= 1.6)", """FootProof.sample(walker, true, last != null && last.tick() == now - 1, distance);
        if (distance >= 1.6)""")

with (resources / "nativecheck.mixins.json").open("x") as file:
    json.dump(dict(required=True, minVersion="0.8", package="dev.afterfall.shotprobe",
                   compatibilityLevel="JAVA_21", mixins=["PaidPostMixin", "InvestigationMixin"]), file)
with (resources / "META-INF/neoforge.mods.toml").open("a") as file:
    file.write('\n[[mixins]]\nconfig="nativecheck.mixins.json"\n')
with Path("build.gradle").open("a") as file:
    file.write("\napply from: 'tools/alpha1-native/client.gradle'\n")
