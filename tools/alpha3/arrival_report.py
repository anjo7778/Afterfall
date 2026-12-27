"""Summarize a stopped arrival benchmark. No server or game files are changed."""
import argparse
from pathlib import Path
import re


def spectator_windows(log):
    """Return the three frame windows measured at the fixed spectator position."""
    windows = re.findall(r"ARRIVAL window=(\d+) spectator=true pos=\(1835[.]5, 77[.]0, 6912[.]5\).*?Summary\[(.*?)\]", log)
    if [i for i, _ in windows] != ["1", "2", "3"]:
        seen = re.findall(r"ARRIVAL window=(\d+) spectator=(\w+) pos=(\([^)]*\))", log)
        raise ValueError(f"Missing or incorrect spectator windows. Observed window, spectator, position: {seen}")
    return windows


def check_errors(side, log):
    """Reject every game error. Name a failed mod registration, which ends a run before any visit."""
    first = next((line for line in log.splitlines() if re.search(
        r"/(?:ERROR|FATAL)(?:\]|/)|Tried to load invalid item|Unknown registry key|No component with type", line)), None)
    if first is None:
        return
    quote = f"First {side} error: {first.strip()[:300]}"
    # NeoForge logs this after any registration exception, then removes modded registry entries.
    if "Rolling back to VANILLA state" in log:
        cause = ("Registrate reported unused register callbacks"
                 if re.search("unused register callback", log, re.IGNORECASE) else "cause not recognized")
        raise ValueError(f"The {side} failed during mod registration, so there was no visit to measure ({cause}). "
                         f"Later unbound registry values follow from the rollback. {quote}")
    raise ValueError(f"Review game errors before comparing performance. {quote}")


def report(server, client, *, radius=None, simulated=False):
    s = (server / "logs/latest.log").read_text(encoding="utf-8", errors="replace")
    c = (client / "logs/latest.log").read_text(encoding="utf-8", errors="replace")
    required = ("1.3.2 (simulated)", "1.3.2 (aeronautics)", "2.0.7 (sable)")
    check_errors("server", s)
    check_errors("client", c)
    for log in (s, c):
        if simulated and (not all(mod in log for mod in required) or "Skipping Entity with id simulated:" in log):
            raise ValueError("Missing extended vehicle profile or skipped Simulated entity")
    if "All dimensions are saved" not in s:
        raise ValueError("Server shutdown incomplete")
    if s.count(" joined the game") != 1 or "Seed: [7211]" not in s or "Stopping!" not in c:
        raise ValueError("Expected one connection to seed 7211 and a clean client stop")
    depot = ("1836, 70, 6923", "create:depot", "createbigcannons:big_cartridge", "createbigcannons:power")
    if not any(all(token in line for token in depot) for line in s.splitlines()):
        raise ValueError("Missing loaded cartridge in server depot query")
    stage = re.search(r"STAGE READY chunks=(\d+) ms=(\d+) peakTickGapMs=(\d+)", s)
    if radius is not None or "STAGE preparing" in s:
        count = (2 * (radius or 4) + 1) ** 2
        if not stage or int(stage[1]) != count or stage.start() > s.index(" joined the game"):
            raise ValueError(f"Expected {count} prepared chunks before login")
        if f"STAGE released {count} tickets (player handoff)" not in s:
            raise ValueError("Area preparation or ticket handoff incomplete")
        print("Prepared chunks, ms, peak tick gap (ms):", *stage.groups())
    block = re.search(r"ARRIVAL block=Block\{create:depot\}.*? ms=(\d+)", c)
    if not block:
        raise ValueError("Client did not receive the test depot")
    print("Depot received (ms):", block.group(1))
    windows = spectator_windows(c)
    frames = over = 0
    seconds = worst = 0.0
    for i, line in windows:
        data = dict(field.split("=") for field in line.split(", "))
        if not 15 <= float(data["seconds"]) < 30:
            raise ValueError("Invalid frame window")
        frames += int(data["frames"])
        over += int(data["over50Ms"])
        seconds += float(data["seconds"])
        worst = max(worst, float(data["worstMs"]))
        print(f"Window {i}  p99 {float(data['p99Ms']):.1f} ms")
    print(f"Total {frames} frames in {seconds:.2f} s, {frames / seconds:.1f} FPS, "
          f"{over} over 50 ms ({100 * over / frames:.1f}%), worst {worst:.1f} ms")
    before, after = s.split(" joined the game")
    print("Backlog warnings before and after login:", before.count("Can't keep up!"), after.count("Can't keep up!"))
    print("Skipped simulated glue entities:", s.count("Skipping Entity with id simulated:honey_glue"))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server", type=Path)
    parser.add_argument("client", type=Path)
    parser.add_argument("--prepared", metavar="RADIUS", type=int, choices=range(1, 8),
                        help="Require successful pre-login preparation at the given radius")
    parser.add_argument("--reference", type=Path, help="Check vehicle data against the unopened military world")
    parser.add_argument("--simulated", action="store_true", help="Require both extended vehicle profiles")
    args = parser.parse_args()
    if args.prepared == 7:
        from verify_vehicles import verify_links
        verify_links(args.server / "world")
    if args.reference:
        from verify_vehicles import verify
        verify(args.reference, args.server, visit=True)
    report(args.server, args.client, radius=args.prepared, simulated=args.simulated or args.prepared == 7)
