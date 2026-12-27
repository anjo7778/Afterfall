"""Stage the exact Alpha 3 vehicle dependencies in a NEW trial directory only."""
import argparse
import hashlib
import json
from pathlib import Path
from urllib.parse import unquote, urlsplit
from urllib.request import urlopen

BASE = {
    "zct_cities-0.58.0.jar": "3f48a94baa2aa31646a9ff4d3a13d172a3fbc976bb45ee324ee603dc3ae70245",
    "create-1.21.1-6.0.10.jar": "ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a",
}


def verified_jars(source, download=False, *, simulated=False):
    """Return the exact profile JARs by name, or fail before anything is written."""
    jars = {}
    for name, digest in BASE.items():
        data = (source / name).read_bytes()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError(f"Unexpected base JAR: {name}")
        jars[name] = data

    releases = json.loads(Path(__file__).with_name("vehicle-mods.json").read_text())
    if simulated:
        releases.extend(json.loads(Path(__file__).with_name("simulated-mods.json").read_text()))
    for entry in releases:
        url = entry["url"]
        parts = urlsplit(url)
        name = unquote(parts.path.rsplit("/", 1)[-1])
        if (parts.scheme != "https" or parts.netloc != "cdn.modrinth.com"
                or Path(name).name != name or not name.endswith(".jar") or name in jars):
            raise ValueError(f"Unexpected artifact: {url}")
        local = source / name
        if download and not local.exists():
            with urlopen(url, timeout=60) as response:
                data = response.read()
        else:
            data = local.read_bytes()
        if hashlib.sha512(data).hexdigest() != entry["sha512"]:
            raise ValueError(f"SHA-512 mismatch: {name}")
        jars[name] = data
    if len(jars) != (7 if simulated else 5):
        raise ValueError("Unexpected number of vehicle profile dependencies")
    return jars


def stage(source, destination, download=False, *, simulated=False):
    if destination.exists():
        raise FileExistsError(f"Choose a new trial directory, refusing {destination}")
    jars = verified_jars(source, download, simulated=simulated)
    destination.mkdir()
    mods = destination / "mods"
    mods.mkdir()
    for name, data in jars.items():
        with (mods / name).open("xb") as output:
            output.write(data)
        print("Verified", name)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="Directory with official ZCT, Create and optionally add-on JARs")
    parser.add_argument("destination", type=Path, help="New empty trial root to create (parent must exist)")
    parser.add_argument("--download", action="store_true", help="Fetch missing add-ons from pinned Modrinth releases")
    parser.add_argument("--simulated", action="store_true", help="Also stage Create Aeronautics and Sable")
    args = parser.parse_args()
    stage(args.source, args.destination, args.download, simulated=args.simulated)
