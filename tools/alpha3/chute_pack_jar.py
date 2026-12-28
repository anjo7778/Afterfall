"""Check the three JARs of the packaged chute guard trial, and prepare and prove its game. Starts no game.

compare DEFAULT OFF ON     The ordinary JAR and the opt-out must be equal and hold no guard. The opt-in may add only the guard,
                           and the unchanged candidate check must still reject it.
trial ON CLASSES OUT       Write a disposable test JAR: the opt-in JAR unchanged, plus the check.
origin LOG                 Prove that the game loaded Afterfall from that JAR in the mods folder.

The rules come from candidate_jar.py. Its own lists stay as they are, other lists apply only during a call from here.
Exit 0 pass, 1 rejected, 5 origin not proven.
"""
import argparse
from pathlib import Path
from zipfile import ZipFile

import candidate_jar

MAIN, GUARD, CHECK = "src/main/java", "src/chuteguard/java", "src/chutepack/java"
GUARD_CLASS = "dev/afterfall/ChuteReachGuard"
TRIAL = "afterfall-chute-pack-trial.jar"


def with_lists(call, *args, **lists):
    """Run one function of candidate_jar.py with other lists, then restore them."""
    saved = {name: getattr(candidate_jar, name) for name in lists}
    try:
        for name, value in lists.items():
            setattr(candidate_jar, name, value)
        return call(*args)
    finally:
        for name, value in saved.items():
            setattr(candidate_jar, name, value)


def contents(jar):
    with ZipFile(jar) as archive:
        return {name: archive.read(name) for name in archive.namelist() if not name.endswith("/")}


def is_guard(name):
    return name.endswith(".class") and candidate_jar.owner(name) == GUARD_CLASS


def differences(label, expected, found):
    return [f"{label}: {name} was added, is missing or differs"
            for name in sorted(expected.keys() | found.keys()) if expected.get(name) != found.get(name)]


def compare(default, off, on, repo=candidate_jar.REPO):
    problems = []
    for label, jar, roots in (("default", default, (MAIN,)), ("opt-out", off, (MAIN,)), ("opt-in", on, (MAIN, GUARD))):
        problems += [f"{label}: {problem}" for problem in with_lists(candidate_jar.inspect, jar, repo, PRODUCTION=roots)]
    ordinary, without, added = contents(default), contents(off), contents(on)
    for label, entries in (("default", ordinary), ("opt-out", without)):
        problems += [f"{label}: holds the guard, {name}" for name in entries if is_guard(name)]
    problems += differences("opt-out against default", ordinary, without)
    problems += differences("opt-in against default", ordinary, {name: data for name, data in added.items() if not is_guard(name)})
    if not any(problem.startswith(f"Not a production class: {GUARD_CLASS}") for problem in candidate_jar.inspect(on, repo)):
        problems.append("the candidate check does not reject the guard")
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    for command, names in (("compare", ("default", "off", "on")), ("trial", ("on", "classes", "target")), ("origin", ("log",))):
        sub = commands.add_parser(command)
        for name in names:
            sub.add_argument(name, type=Path)
    args = parser.parse_args(argv)

    if args.command == "origin":
        return with_lists(candidate_jar.main, ["origin", str(args.log)], TRIAL=TRIAL)
    if args.command == "trial":
        try:
            added = with_lists(candidate_jar.make_trial, args.on, args.classes, args.target,
                               PRODUCTION=(MAIN, GUARD), FIXTURES=(CHECK,))
        except (OSError, ValueError) as problem:
            print("FAIL", problem)
            return 1
        print(f"Test JAR holds the opt-in JAR unchanged and {len(added)} classes of the check. Never use it outside this check")
        return 0
    problems = compare(args.default, args.off, args.on)
    for problem in problems:
        print("FAIL", problem)
    if problems:
        return 1
    print("PASS default and opt-out are equal and hold no guard. The opt-in adds only the guard, and no candidate can hold it")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
