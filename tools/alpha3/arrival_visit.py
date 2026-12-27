"""Check one stopped arrival visit by itself, with the same rules the pair comparison uses.

Read-only, starts nothing, and the benchmark does not use it. Every group of checks runs even if
another fails. A pass means this half is usable. It is not a comparison and gives no pair result.
"""
import argparse
from pathlib import Path

from arrival_pair import read_run
from arrival_render import details, statuses, steady, summarize, terrain
from verify_vehicles import verify_links

CAP, SPREAD = 65, 8  # The load rules in arrival_pair.match.


def check_load(loads):
    """Apply the CPU cap to one visit and print what a partner visit would have to match."""
    if not {"visit", "initial", "preparation", "startup"} <= loads.keys():
        raise ValueError(f"Missing load evidence, only {sorted(loads)}")
    busy = {key: round(value, 1) for key, value in loads.items() if not 0 <= value <= CAP}
    if busy:
        raise ValueError(f"CPU load outside 0 to {CAP}%: {busy}")
    for key in ("startup", "initial", "visit"):
        print(f"A partner visit needs {key} load from {max(0, loads[key] - SPREAD):.1f}% "
              f"to {min(CAP, loads[key] + SPREAD):.1f}%")


def check(reference, server, sky=False):
    """Return the failed groups as (name, reason)."""
    client = server.with_name(server.name + "Client")
    loads, failed = {}, []

    def log(root):
        return (root / "logs/latest.log").read_text(encoding="utf8")

    def run():
        loads.update(read_run(server, reference, "normal")[1])

    groups = (
        ("errors, settings, loot, frame windows and samples", run),
        ("CPU load", lambda: check_load(loads)),
        ("vehicle links", lambda: verify_links(server / "world")),
        ("chunk status", lambda: terrain(statuses(reference), statuses(server / "world"), log(server))),
        ("spectator hold", lambda: steady(log(client))),
        ("camera and frame trace", lambda: summarize(details(log(client), sky))),
    )
    for name, action in groups:
        print(f"-- {name}")
        try:
            action()
        except Exception as problem:  # Damaged evidence can fail in many ways. Report it and go on.
            failed.append((name, f"{type(problem).__name__}: {problem}"))
    return failed


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("reference", type=Path, help="Unchanged starting world, such as fullPerfG/world")
    parser.add_argument("server", type=Path, help="Stopped server root with a matching Client root")
    parser.add_argument("--sky", action="store_true", help="The visit used the sky camera")
    args = parser.parse_args(argv)
    for path in (args.reference / "level.dat", args.server / "world/level.dat"):
        if not path.is_file():
            parser.error(f"{path} not found")
    failed = check(args.reference, args.server, args.sky)
    for name, reason in failed:
        print(f"FAIL {name}: {reason}")
    if not failed:
        print("PASS this visit alone. No comparison was made")
    return int(bool(failed))


if __name__ == "__main__":
    raise SystemExit(main())
