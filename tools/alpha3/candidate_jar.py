"""Check the opt-in ZCT candidate JAR of Afterfall, and prepare and prove its hosted trial. Starts no game.

inspect CANDIDATE             Every entry must come from a production source or resource folder, and nothing may be missing.
trial CANDIDATE CLASSES OUT   Write a disposable test JAR: every candidate entry unchanged, plus the two accepted fixtures.
                              They use package-private Afterfall classes, so they cannot be a second mod.
origin LOG                    Prove that the game loaded Afterfall from that JAR in the mods folder.

Exit 0 pass, 1 rejected, 5 origin not proven. Needs Python 3.11 or later, no other package.
"""
import argparse
from pathlib import Path
import re
import tomllib
from zipfile import ZIP_DEFLATED, ZipFile

REPO = Path(__file__).resolve().parents[2]
PRODUCTION = ("src/main/java", "src/enginefuel/java")
FIXTURES = ("src/citystate/java", "src/cityfuel/java")
RESOURCES = ("src/main/resources", "src/generated/resources")
MANIFEST, METADATA, LICENSE = "META-INF/MANIFEST.MF", "META-INF/neoforge.mods.toml", "META-INF/LICENSE"
TRIAL = "afterfall-candidate-trial.jar"
FOUND = re.compile(r'Found mod file "([^"]+)"(.*)')
LOOSE = ("main", "classes", "resources")  # Folder names of Gradle's class and resource output.


def files(repo, roots, pattern="*"):
    """Every file below the given folders, by its name inside a JAR."""
    return {path.relative_to(repo / root).as_posix(): path
            for root in roots for path in (repo / root).rglob(pattern) if path.is_file()}


def sources(repo, roots):
    return {name.removesuffix(".java") for name in files(repo, roots, "*.java")}


def owner(name):
    """The source file, without its ending, of a class or nested class."""
    return name.removesuffix(".class").split("$", 1)[0]


def check_metadata(data):
    try:
        text = data.decode("utf8")
        mods = [mod.get("modId") for mod in tomllib.loads(text).get("mods", [])]
    except ValueError as problem:
        return [f"{METADATA} cannot be read: {problem}"]
    problems = [] if mods == ["afterfall"] else [f"Expected afterfall as the only mod, found {mods}"]
    return problems + ([f"{METADATA} has unfilled values"] if "${" in text else [])


def inspect(jar, repo=REPO):
    """Return every reason to reject the JAR."""
    production, resources = sources(repo, PRODUCTION), files(repo, RESOURCES)
    resources[LICENSE] = repo / "LICENSE"
    problems, seen, classes = [], set(), set()
    with ZipFile(jar) as archive:
        for info in archive.infolist():
            name = info.filename
            if name in seen:
                problems.append(f"Duplicate entry: {name}")
            seen.add(name)
            if info.is_dir():
                continue
            data = archive.read(info)
            if name.lower().endswith((".jar", ".zip")) or data.startswith(b"PK\x03\x04"):
                problems.append(f"Nested archive: {name}")
            elif name.endswith(".class"):
                classes.add(owner(name))
                if owner(name) not in production:
                    problems.append(f"Not a production class: {name}")
                elif not data.startswith(b"\xca\xfe\xba\xbe"):
                    problems.append(f"Not a class file: {name}")
            elif name == METADATA:
                problems += check_metadata(data)  # Gradle fills in the versions, so it differs from the source.
            elif name in resources:
                if data != resources[name].read_bytes():
                    problems.append(f"Differs from its source: {name}")
            elif name != MANIFEST:
                problems.append(f"Unexpected entry: {name}")
    problems += [f"Missing class: {name}" for name in sorted(production - classes)]
    problems += [f"Missing file: {name}" for name in sorted({*resources, MANIFEST, METADATA} - seen)]
    return problems


def make_trial(candidate, classes, target, repo=REPO):
    """Write the test JAR and return the names of the added fixture classes."""
    problems = inspect(candidate, repo)
    if problems:
        raise ValueError(f"The candidate was rejected: {problems[0]}")
    production, fixtures = sources(repo, PRODUCTION), sources(repo, FIXTURES)
    added = {}
    for name, path in sorted(files(classes, (".",), "*.class").items()):
        if owner(name) in fixtures:
            added[name] = path.read_bytes()
        elif owner(name) not in production:
            raise ValueError(f"Unknown compiled class: {name}")
    missing = fixtures - {owner(name) for name in added}
    if missing or not fixtures:
        raise ValueError(f"Fixtures were not compiled: {sorted(missing)}")
    with ZipFile(candidate) as source, ZipFile(target, "x", ZIP_DEFLATED) as output:
        for info in source.infolist():
            output.writestr(info, source.read(info))
        for name, data in added.items():
            output.writestr(name, data)
    with ZipFile(candidate) as source, ZipFile(target) as output:
        if (output.namelist() != source.namelist() + list(added)
                or any(output.read(name) != source.read(name) for name in source.namelist())):
            raise ValueError("The test JAR does not hold the candidate unchanged")
    return list(added)


def check_origin(log):
    """The loader names every mod file it finds, and where. The path of the checkout may contain Afterfall as well."""
    found = {(name, "mods folder locator" in rest) for name, rest in FOUND.findall(log)
             if "afterfall" in name.lower() or name in LOOSE}
    if found != {(TRIAL, True)}:
        return [f"Expected only {TRIAL} from the mods folder, found {sorted(found)}"]
    return []


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("inspect").add_argument("candidate", type=Path)
    trial = commands.add_parser("trial")
    for name in ("candidate", "classes", "target"):
        trial.add_argument(name, type=Path)
    commands.add_parser("origin").add_argument("log", type=Path)
    args = parser.parse_args(argv)

    if args.command == "origin":
        problems = check_origin(args.log.read_text(encoding="utf8", errors="replace") if args.log.is_file() else "")
        for problem in problems:
            print("INCOMPLETE", problem)
        if not problems:
            print("PASS Afterfall was loaded only from", TRIAL)
        return 5 if problems else 0
    if args.command == "trial":
        try:
            added = make_trial(args.candidate, args.classes, args.target)
        except (OSError, ValueError) as problem:
            print("FAIL", problem)
            return 1
        print(f"Test JAR holds the candidate unchanged and {len(added)} fixture classes. Never use it outside this check")
        return 0
    problems = inspect(args.candidate)
    for problem in problems:
        print("FAIL", problem)
    if problems:
        return 1
    print(f"PASS {args.candidate.name} holds only Afterfall and the engine fuel fix, {len(sources(REPO, PRODUCTION))} source files. "
          "No game was started")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
