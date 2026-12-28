"""Count the data registries of the pinned ZCT JAR and list ids that may name a home or service building.

Reads only the list of file names in the JAR. No file inside it is opened, extracted or copied, and classes and
assets are skipped. An id is a hint for a person to check. It does not prove how a building is used or where it
stands in a world, and finding none does not prove that ZCT has no such building.
"""
import argparse
from collections import Counter
import hashlib
import io
from pathlib import Path, PurePosixPath
import re
import zipfile

from vehicle_profile import BASE

JAR = "zct_cities-0.58.0.jar"
SHOWN = 25  # Per kind and registry. The total is always printed.
# A letter before the word rules it out, so a warehouse is not a house.
KINDS = {kind: re.compile(rf"(?<![a-z])(?:{words})") for kind, words in {
    "home": "home|house|apartment|residen|cottage|villa(?!ge)|bungalow|duplex|condo|mansion",
    "hospital": "hospital|clinic|medic|infirmary",
    "police": "police|sheriff|precinct",
    "fire": r"fire[_\-/]?(?:station|house|dep|brigade)",
}.items()}
# These describe goods, items or single blocks. Loot of every kind was found inside one military base.
NOT_BUILDINGS = {"loot_table", "loot_modifiers", "recipe", "advancement", "tags/item", "tags/block"}


def split(name):
    """Return the registry folder and id of a data file, or None for any other file."""
    parts = PurePosixPath(name).parts
    if len(parts) < 3 or parts[0] != "data" or name.endswith("/"):
        return None
    space, rest = parts[1], list(parts[2:])
    depth = 1
    if rest[0] == "tags":
        depth = 3 if rest[1:2] == ["worldgen"] else 2
    elif rest[0] in ("worldgen", "neoforge", "zct", "zct_cities"):  # Mod registries have their namespace in front.
        depth = 2
    depth = min(depth, len(rest) - 1)
    registry = "/".join(rest[:depth]) or "(no folder)"
    return registry, f"{space}:{PurePosixPath(*rest[depth:]).with_suffix('')}"


def study(names):
    """Return the number of files per registry, and the candidate ids by kind and registry."""
    counts, found = Counter(), {}
    for name in sorted(set(names)):
        entry = split(name)
        if entry is None:
            continue
        registry, label = entry
        counts[registry] += 1
        if registry not in NOT_BUILDINGS:
            for kind, words in KINDS.items():
                if words.search(label.split(":", 1)[1].lower()):
                    found.setdefault((kind, registry), []).append(label)
    return counts, found


def report(counts, found):
    """Return the report as lines of text."""
    lines = [f"Data files {sum(counts.values())} in {len(counts)} registries"]
    lines += [f"  {registry} {count}" for registry, count in sorted(counts.items())]
    lines.append(f"Structures registered with Minecraft {counts['worldgen/structure']}, "
                 f"structure files {counts['structure']}")
    for kind in KINDS:
        rows = [(registry, ids) for (name, registry), ids in sorted(found.items()) if name == kind]
        lines.append(f"Candidate ids for {kind} {sum(len(ids) for _, ids in rows)}")
        for registry, ids in rows:
            lines.append(f"  {registry} {len(ids)}" + (f", first {SHOWN}" if len(ids) > SHOWN else ""))
            lines += [f"    {label}" for label in ids[:SHOWN]]
    return lines


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("jar", type=Path)
    args = parser.parse_args(argv)
    data = args.jar.read_bytes()
    if hashlib.sha256(data).hexdigest() != BASE[JAR]:
        print(f"FAIL {args.jar.name} is not the pinned {JAR}")
        return 1
    with zipfile.ZipFile(io.BytesIO(data)) as jar:
        counts, found = study(jar.namelist())
    if not counts:
        print("FAIL no data files listed in the JAR")
        return 1
    print("\n".join(report(counts, found)))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
