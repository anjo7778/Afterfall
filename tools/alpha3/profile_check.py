"""Check the generator inputs that a save does not contain: the mod files and ZCT's own settings, after a hosted run.

save_check.py already compares seed, generator settings, mod ids, mod versions and data packs between two saves. It cannot
see a JAR with other content but the same version, or a changed ZCT setting. Both can change newly generated chunks.

Every JAR must still match its pinned hash. ZCT's three known settings must have the values of all earlier trials.
With a second folder, all of ZCT's settings must also be equal in both. This reads the state after a run, so a setting
that was changed and changed back in between is not seen.
Read-only, starts no game. Exit 0 pass, 1 failure, 2 incomplete evidence. Needs Python 3.11 or later.
"""
import argparse
import hashlib
import json
from pathlib import Path
import tomllib
from urllib.parse import unquote

from vehicle_profile import BASE

CONFIG = "config/zct_cities-common.toml"
SETTINGS = {"generateCities": True, "generateVehicles": True, "warmupRadius": 2500}


def pins():
    """The seven files of the vehicle profile, as vehicle_profile.py stages them."""
    found = dict(BASE)
    for name in ("vehicle-mods.json", "simulated-mods.json"):
        for entry in json.loads(Path(__file__).with_name(name).read_text(encoding="utf8")):
            found[unquote(entry["url"].rsplit("/", 1)[-1])] = entry["sha512"]
    return found


def check_jars(root, expected, own=()):
    """Files named in own are Afterfall test JARs without a fixed hash. candidate_jar.py judges those."""
    failures = []
    present = {path.name: path for path in (root / "mods").glob("*") if path.is_file()}
    for name in sorted(expected.keys() | present.keys()):
        if name not in present:
            failures.append(f"{name} is missing from the mods folder")
        elif name in own:
            print(f"Not pinned: {name}, SHA-256 {hashlib.sha256(present[name].read_bytes()).hexdigest()}")
        elif name not in expected:
            failures.append(f"{name} is not part of the profile")
        else:
            kind = hashlib.sha256 if len(expected[name]) == 64 else hashlib.sha512
            if kind(present[name].read_bytes()).hexdigest() != expected[name]:
                failures.append(f"{name} does not match its pinned hash")
    print(f"{root}: {len(present)} mod files, {len(expected)} pinned")
    return failures


def flat(table, path=""):
    for key, value in table.items():
        if isinstance(value, dict):
            yield from flat(value, f"{path}{key}.")
        else:
            yield path + key, value


def settings(root):
    """ZCT's settings by full name, without comments or order. None if the file is absent."""
    path = root / CONFIG
    return dict(flat(tomllib.loads(path.read_text(encoding="utf-8-sig")))) if path.is_file() else None


def check_settings(root, values):
    if values is None:
        return [], [f"{root} has no {CONFIG}, so ZCT's settings are unknown"]
    failures, review = [], []
    print(f"{root}: {len(values)} ZCT settings")
    for name, expected in SETTINGS.items():
        found = [value for key, value in values.items() if key.rsplit(".", 1)[-1] == name]
        print(f"  {name} = {found}")
        if not found:
            review.append(f"{root}: ZCT setting {name} was not found")
        elif found != [expected]:
            failures.append(f"{root}: ZCT setting {name} is {found}, expected {expected}")
    override = sorted(path.name for path in root.glob("saves/*/serverconfig/zct_cities*"))
    if override:
        review.append(f"{root}: a world has its own ZCT settings, which were not judged: {override}")
    return failures, review


def check(roots, expected, own=()):
    failures, review, sides = [], [], []
    for root in roots:
        failures += check_jars(root, expected, own)
        sides.append(settings(root))
        result = check_settings(root, sides[-1])
        failures += result[0]
        review += result[1]
    if len(sides) == 2 and None not in sides:
        a, b = sides
        changed = sorted(key for key in a.keys() | b.keys() if (key in a, a.get(key)) != (key in b, b.get(key)))
        print("ZCT settings that differ between the two folders", len(changed))
        for key in changed:
            failures.append(f"ZCT setting {key} differs: {a.get(key, 'absent')} and {b.get(key, 'absent')}")
    return failures, review


def extra(text):
    name, _, digest = text.partition("=")
    if not name or len(digest) not in (64, 128) or set(digest) - set("0123456789abcdef"):
        raise argparse.ArgumentTypeError("Expected NAME=HASH with a lowercase SHA-256 or SHA-512")
    return name, digest


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with mods and config")
    parser.add_argument("second", type=Path, nargs="?", help="Another stopped game directory with the same profile")
    parser.add_argument("--extra", type=extra, action="append", default=[], metavar="NAME=HASH",
                        help="Another pinned mod file, such as tacz.jar")
    parser.add_argument("--own", action="append", default=[], metavar="NAME", help="Afterfall test JAR, required but not pinned")
    args = parser.parse_args(argv)
    roots = [args.root, *([args.second] if args.second else [])]
    if len(roots) == 2 and roots[0].resolve() == roots[1].resolve():
        parser.error("Both paths are the same folder")
    try:
        # An own JAR is required as well. Its empty hash is never compared.
        failures, review = check(roots, {**pins(), **dict(args.extra), **dict.fromkeys(args.own, "")}, args.own)
    except (OSError, ValueError) as problem:
        failures, review = [f"The profile could not be read: {problem!r}"], []
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS the mod files and ZCT's settings are those of the reviewed profile")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
