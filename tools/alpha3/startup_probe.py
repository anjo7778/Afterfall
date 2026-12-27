"""Run ONE dedicated server through mod loading only, in a new directory. No world is opened.

A blank level-name makes NeoForge 21.1.235 return after loading mods and before it creates a
world. Without --launch this only checks the inputs and prints the plan. Never downloads.
"""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import time

from startup_tally import main as tally
from vehicle_profile import stage, verified_jars

FLAGS = ["-XX:ActiveProcessorCount=2", "-Xmx3G", "-XX:+UseG1GC"]
PROPERTIES = "level-name=\nserver-ip=127.0.0.1\nmax-players=1\nenable-rcon=false\nenable-query=false\n"
REDIRECTS = ("world", "universe", "gameDir", "initSettings", "forceUpgrade", "eraseCache", "recreateRegionFiles")
REPO = Path(__file__).resolve().parents[2]


def read_arguments(path):
    """Read the exported argument file, one quoted value per line. Refuse anything that could open a world."""
    values = [json.loads(line) for line in path.read_text(encoding="utf8").splitlines() if line.strip()]
    if not values or not all(isinstance(value, str) for value in values) or "-cp" not in values:
        raise ValueError("Expected the exported server argument file")
    current = 0
    for i, value in enumerate(values):
        # The exported pair "--gameDir" "." is the new directory, because run() starts there.
        if value == "--gameDir" and values[i + 1:i + 2] == ["."]:
            current += 1
            if current > 1:
                raise ValueError("Duplicate --gameDir")
            continue
        # Option parsers can also accept one dash, an equals sign or a shortened name.
        name = value.lstrip("-").split("=", 1)[0] if value.startswith("-") else ""
        if name and any(option.startswith(name) for option in REDIRECTS):
            raise ValueError(f"Argument could redirect the server: {value}")
        if re.match(r"-Xm[xs]|-XX:ActiveProcessorCount|-XX:\+Use\w*GC|-Dneoforge\.gameTestServer", value):
            raise ValueError(f"Argument conflicts with the probe settings: {value}")
    return values


def read_environment(path):
    values = json.loads(path.read_text(encoding="utf8"))
    if not isinstance(values, dict) or not all(isinstance(value, str) for value in values.values()):
        raise ValueError("Expected the exported server environment")
    return values


def find_java():
    """Identify Java 21 from its release file, without starting it."""
    home = Path(os.environ.get("JAVA_HOME") or "missing-java-home")
    release = home / "release"
    if not release.is_file() or not re.search(r'^JAVA_VERSION="21[."]', release.read_text(encoding="utf8"), re.M):
        raise ValueError("JAVA_HOME must point to Java 21")
    java = home / "bin" / ("java.exe" if os.name == "nt" else "java")
    if not java.is_file():
        raise FileNotFoundError(java)
    return java


def check_destination(path):
    path = path.resolve()
    if not re.fullmatch(r"startup-probe-[0-9A-Za-z-]+", path.name):
        raise ValueError("Name the new directory startup-probe-STAMP")
    if path.exists():
        raise FileExistsError(f"Refusing to reuse {path}")
    if not path.parent.is_dir():
        raise FileNotFoundError(path.parent)
    if path.is_relative_to(REPO):
        raise ValueError("Keep trial files outside the Git checkout")
    return path


def run(command, directory, environment, limit):
    """Wait at most limit seconds, then kill only this process. Always record the outcome."""
    record = {"exit": None, "timed_out": False, "seconds": None}
    began = time.monotonic()
    with (directory / "console.txt").open("xb") as console:
        process = subprocess.Popen(command, cwd=directory, env=environment, stdin=subprocess.DEVNULL,
                                   stdout=console, stderr=subprocess.STDOUT,
                                   creationflags=getattr(subprocess, "BELOW_NORMAL_PRIORITY_CLASS", 0))
        try:
            record["exit"] = process.wait(timeout=limit)
        except subprocess.TimeoutExpired:
            record["timed_out"] = True
        finally:
            if process.poll() is None:
                process.kill()
                process.wait(timeout=30)
            record["seconds"] = round(time.monotonic() - began, 1)
            (directory / "probe.json").write_text(json.dumps(record), encoding="utf8")
    return record


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="Existing directory with the seven verified JARs")
    parser.add_argument("arguments", type=Path, help="Exported runServer.args")
    parser.add_argument("environment", type=Path, help="Exported runServer.env")
    parser.add_argument("destination", type=Path, help="New directory named startup-probe-STAMP")
    parser.add_argument("--limit", type=int, default=300, help="Seconds before the process is killed, 30 to 600")
    parser.add_argument("--accept-eula", action="store_true", help="Confirm acceptance of the Minecraft EULA")
    parser.add_argument("--launch", action="store_true", help="Start the server. Omit to check inputs only")
    args = parser.parse_args(argv)
    if not 30 <= args.limit <= 600:
        parser.error("--limit must be from 30 to 600 seconds")
    if args.launch and not args.accept_eula:
        parser.error("--launch requires --accept-eula")

    destination = check_destination(args.destination)
    read_arguments(args.arguments)
    environment = os.environ | read_environment(args.environment)
    command = [str(find_java()), *FLAGS, f"@{args.arguments.resolve()}"]
    if not args.launch:
        print("Verified", len(verified_jars(args.source, simulated=True)), "JARs. Nothing written or started.")
        print("Would create", destination, "and run", command, "for at most", args.limit, "seconds")
        return 0
    stage(args.source, destination, simulated=True)
    (destination / "eula.txt").write_text("eula=true\n", encoding="utf8")
    (destination / "server.properties").write_text(PROPERTIES, encoding="utf8")
    print("Outcome", run(command, destination, environment, args.limit))
    return tally([destination])


if __name__ == "__main__":
    raise SystemExit(main())
