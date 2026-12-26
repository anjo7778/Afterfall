"""Inspect unmodified external releases and probe dedicated class loading before the EULA stop."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import urllib.request
import zipfile

INSTALLERS = {
    "21.1.235": "58edd322dc3cbbcd5c75d9a44f93d01211fda2953665483077ddd41fbecf942c",
    "21.1.262": "e86f5d78ed310465bd1ecf79823abcbc58782699b068ac776f4c5e226d994a8f",
}
MODS = {
    "coroutil": ("coroutil-237749", "7796187",
                 "097434e256a428335cc4e9b718ad7bb9c6804c2c775aa3dd7149a6904adca2bc"),
    "zombieawareness": ("zombie-awareness-237754", "5731744",
                        "8152f9fa4c0c3cdb6541ac46d852902617e80ccd121cfa43412c0b56045b40ae"),
}
PROFILES = {"loader": (), "library": ("coroutil",), "pair": tuple(MODS)}
CLIENT = "net.minecraft.client.server.IntegratedServer"
MIXIN = "zombieawareness.mixins.json:MixinIntegratedServer"


def download(url, path, expected):
    # Only materialize the exact upstream files in this invocation's fresh directory.
    with urllib.request.urlopen(url, timeout=60) as response, path.open("xb") as dest:
        shutil.copyfileobj(response, dest)
    actual = hashlib.sha256(path.read_bytes()).hexdigest()
    if actual != expected:
        raise ValueError(f"{path.name} SHA-256 mismatch: {actual}")
    print(f"AF_BOOT verified {path.name} sha256={actual}", flush=True)
    return path


def inspect_provider(jar):
    with zipfile.ZipFile(jar) as archive:
        metadata = archive.read("META-INF/neoforge.mods.toml").decode()
        if 'config="zombieawareness.mixins.json"' not in metadata:
            raise ValueError("Expected mixin registration missing")
        config = json.loads(archive.read("zombieawareness.mixins.json"))
    groups = [group for group in ("mixins", "client", "server")
              if "MixinIntegratedServer" in config.get(group, [])]
    print(f"AF_BOOT MixinIntegratedServer groups={groups} plugin={'plugin' in config}", flush=True)
    return groups


def classify(log, expected, loader):
    """Distinguish NeoGradle's side rejection from a missing class in a server install."""
    clean = re.sub(r"\x1b\[[0-9;]*m", "", log)
    if "Launching target 'forgeserver'" not in clean or f"NeoForge {loader} (neoforge)" not in clean:
        raise ValueError("Wrong distribution or loader version")
    for mod in ("neoforge", "afterfall", *MODS):
        loaded = f"({mod})" in clean
        if loaded != (mod == "neoforge" or mod in expected):
            raise ValueError(f"Incorrect runtime mod list for {mod}")
    invalid = False
    missing = False
    for line in clean.splitlines():
        normalized = line.replace("/", ".")
        if "for invalid dist" in line:
            if CLIENT not in normalized or "DEDICATED_SERVER" not in line:
                raise ValueError(f"Unrelated distribution error: {line}")
            invalid = True
        if MIXIN in line and CLIENT in normalized and "was not found" in line:
            missing = True
        if CLIENT in normalized and ("Error loading class:" in line or "ClassNotFoundException" in line):
            missing = True
        if re.search(r"/(?:ERROR|FATAL)\]", line) and not (
                CLIENT in normalized and "for invalid dist DEDICATED_SERVER" in line):
            raise ValueError(f"Unexpected loader error: {line}")
    if (invalid or missing) and "zombieawareness" not in expected:
        raise ValueError("IntegratedServer problem already present in the control")
    if invalid:
        return "invalid-distribution"
    if missing:
        return "missing-client-target"
    return "no-signature-observed"


def run_java(cwd, args, output, timeout):
    with output.open("x", encoding="utf-8") as stream:
        try:
            subprocess.run(["java", *args], cwd=cwd, stdin=subprocess.DEVNULL,
                           stdout=stream, stderr=subprocess.STDOUT, timeout=timeout, check=True)
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired):
            print(output.read_text(errors="replace")[-3000:])
            raise


LOCAL_SETTINGS = "server-ip=127.0.0.1\nserver-port=0\n"


def verify_stop(work, log):
    # NeoForge checks agreement before forceSave(), even with --initSettings.
    if "You need to agree to the EULA" not in log:
        raise ValueError("Missing the expected pre-agreement stop")
    eula = (work / "eula.txt").read_text()
    if re.findall(r"(?m)^eula=(.*)$", eula) != ["false"]:
        raise ValueError("Expected an unaccepted EULA")
    if (work / "server.properties").read_text(encoding="latin1") != LOCAL_SETTINGS:
        raise ValueError("Unexpected change to the preflight settings")
    if (work / "world").exists() or "Starting Minecraft server on" in log:
        raise ValueError("Unexpected world or listener")


def boot(root, loader, profile, jars):
    expected = PROFILES[profile]
    work = root / profile
    mods = work / "mods"
    mods.mkdir(parents=True)
    # The official launcher resolves libraries relative to the process working directory.
    # Hard-link only the installed files. Every run gets independent settings, logs and mods.
    shutil.copytree(root / "install" / "libraries", work / "libraries", copy_function=os.link)
    for mod in expected:
        shutil.copyfile(jars[mod], mods / jars[mod].name)
    name = "win_args.txt" if os.name == "nt" else "unix_args.txt"
    args = f"libraries/net/neoforged/neoforge/{loader}/{name}"
    settings = work / "server.properties"
    settings.write_text(LOCAL_SETTINGS, encoding="ascii")
    output = work / "console.log"
    run_java(work, ["-Xmx1G", f"@{args}", "--initSettings", "nogui"], output, 180)
    text = output.read_text(errors="replace")
    verify_stop(work, text)
    for line in text.splitlines():
        if "IntegratedServer" in line or "You need to agree to the EULA" in line or "/ERROR]" in line:
            print(line)
    result = classify(text, expected, loader)
    print(f"AF_BOOT loader={loader} profile={profile} result={result} stage=pre-agreement", flush=True)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("loader", choices=INSTALLERS)
    parser.add_argument("directory", type=Path, help="new disposable directory outside the checkout")
    parser.add_argument("--inspect-only", action="store_true", help="download and check metadata without Java")
    args = parser.parse_args()
    root = args.directory.resolve()
    root.mkdir(parents=True, exist_ok=False)
    jars = {}
    for mod, (project, file_id, sha) in MODS.items():
        url = f"https://www.cursemaven.com/curse/maven/{project}/{file_id}/{project}-{file_id}.jar"
        jars[mod] = download(url, root / f"{mod}.jar", sha)
    inspect_provider(jars["zombieawareness"])
    version = args.loader
    base = "https://maven.neoforged.net/releases/net/neoforged/neoforge"
    installer = download(f"{base}/{version}/neoforge-{version}-installer.jar",
                         root / "installer.jar", INSTALLERS[version])
    if args.inspect_only:
        return
    install = root / "install"
    install.mkdir()
    run_java(install, ["-jar", str(installer), "--installServer"], root / "install.log", 540)
    results = {name: boot(root, version, name, jars) for name in PROFILES}
    result = results["pair"]
    if result != "no-signature-observed":
        print(f"::warning::Zombie Awareness {result} on {version} without Afterfall. Keep unpinned.")
    else:
        print("AF_BOOT early class loading alone is insufficient for pack approval.")


if __name__ == "__main__":
    main()
