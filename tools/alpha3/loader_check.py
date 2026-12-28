"""Prove which NeoForge version made the saves of a trial. The game writes its mod list into every level.dat.

Read-only. Exit 0 every save names the expected version, 6 not proven. Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path

from reopen_check import PASSES


def check(root, version):
    import nbtlib

    problems = []
    for number in range(1, PASSES + 1):
        path = root / "copies" / str(number) / "level.dat"
        if not path.is_file():
            problems.append(f"Save {number} is missing")
            continue
        listed = nbtlib.load(path).get("fml", {}).get("LoadingModList", [])
        mods = {str(mod["ModId"]): str(mod["ModVersion"]) for mod in listed}
        print(f"Save {number}: NeoForge {mods.get('neoforge')}, Afterfall {mods.get('afterfall')}, {len(mods)} mods")
        if mods.get("neoforge") != version:
            problems.append(f"Save {number} was made with NeoForge {mods.get('neoforge')}, expected {version}")
        if "afterfall" not in mods:
            problems.append(f"Save {number} was made without Afterfall")
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with copies")
    parser.add_argument("--neoforge", required=True, help="Expected version, such as 21.1.262")
    args = parser.parse_args(argv)
    problems = check(args.root, args.neoforge)
    for problem in problems:
        print("INCOMPLETE", problem)
    if problems:
        return 6
    print(f"PASS all saves were made with NeoForge {args.neoforge}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
