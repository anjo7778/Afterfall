"""Integrate the actual hearing implementation in a disposable, pinned public combined core."""
import os
from pathlib import Path
import shutil
import subprocess

here = Path(__file__).resolve().parent
core = Path.cwd()
if (os.environ.get("RUNNER_ENVIRONMENT") != "github-hosted"
        or os.environ.get("GITHUB_REF") != "refs/heads/codex/ci-alpha1-checks"
        or subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        != "ffcba550dd00ccc6fbb6271c71daa86fbe42cd16"
        or subprocess.check_output(["git", "status", "--porcelain"])):
    raise SystemExit("Expected fresh public combined checkout on the isolated runner")


def verify(path, sha):
    if subprocess.check_output(["git", "hash-object", str(path)], text=True).strip() != sha:
        raise SystemExit(f"Review changed input {path.name}")


def replace(path, old, new):
    text = path.read_text()
    if text.count(old) != 1:
        raise SystemExit(f"Unexpected registration in {path.name}")
    path.write_text(text.replace(old, new))


java = core / "src/main/java/dev/afterfall"
assets = core / "src/main/resources"
metadata = assets / "META-INF/neoforge.mods.toml"
verify(java / "Afterfall.java", "c16c9830352687f2d82ed903c8416d101c6b61c5")
verify(java / "AfterfallConfig.java", "390a18756b6ccd4a54b2f88efc70bf8cc508305e")
verify(java / "ZombieHearing.java", "959269311be7416e3d572e3e2b4cbcf6f4967d93")
verify(java / "NoiseWindow.java", "a91bb4b42b9b67053832030403400f8cbb059c81")
verify(metadata, "57db1afc71160fff05fd0e70e06fd3b90c6af2b9")
verify(core / "build.gradle", "efc3d30fdf9a423076f180b521f7c9a79548c68c")

# Allow only the five runtime classes. Never run the instrumented trial assembler on this tree.
sources = {
    "NativeHearing": "2532632200a6f2feb11c21cd2d48f7141dfbaef6",
    "Investigation": "b2510164ddda38c1c1a3c79037b973423c459843",
    "InvestigationMixin": "9cc37cec6326a658a33356c92dc276c949dd6103",
    "PaidNoise": "7f5eb048cb00c0e9a33c3c8311fbbae3b2e82560",
    "PaidPostMixin": "fa4d82c6d39c7535030eecd8b16d139938ee2680"
}
for name, fingerprint in sources.items():
    src = here.parent / "alpha1-native" / (name + ".java")
    verify(src, fingerprint)
    dst = (java / "shotprobe" if name.endswith("Mixin") else java) / src.name
    dst.parent.mkdir(exist_ok=True)
    if dst.exists():
        raise SystemExit("Refusing to overwrite a second hearing implementation")
    shutil.copyfile(src, dst)

replace(java / "Afterfall.java", "ZombieHearing::onNoise);", """NativeHearing::noise);
        NeoForge.EVENT_BUS.addListener(NativeHearing::tick);
        NeoForge.EVENT_BUS.addListener(NativeHearing::leave);""")
replace(java / "AfterfallConfig.java", "SPEC = builder.build();",
        "NativeHearing.configure(builder);\n        SPEC = builder.build();")
for method in ("busy", "eligible"):
    replace(java / "ZombieHearing.java", f"private static boolean {method}(", f"static boolean {method}(")

descriptor = "afterfall.hearing.mixins.json"
shutil.copyfile(here / descriptor, assets / descriptor)
with metadata.open("a") as file:
    file.write("""
[[mixins]]
config="afterfall.hearing.mixins.json"

[[dependencies.afterfall]]
modId="tacz"
type="required"
versionRange="[1.2.0-hotfix2]"
ordering="AFTER"
side="BOTH"
""")
with (core / "build.gradle").open("a") as file:
    file.write("\napply from: '../suite/tools/alpha1-city-hearing/city.gradle'\n")
