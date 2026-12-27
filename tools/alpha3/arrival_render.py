"""Compare vehicle and sky views on two stopped copies of a previously generated base."""
import argparse
from collections import Counter
import io
from pathlib import Path
import re
import zlib

from arrival_pair import match, read_run, trace
from verify_vehicles import verify_links


STAGES = ("pre", "sky", "solid", "cutout", "entities", "blockEntities", "translucent", "particles", "end")
FIELDS = {"frame", "startUs", "gapUs", "loads", "cpuUs", "tickUs", "pitch", "angles",
          "yaw", "sourcePitch", "sourceYaw", *STAGES}


def statuses(world):
    """Read overworld generation status only. This fixture uses internal zlib records."""
    result = {}
    for path in (world / "region").glob("r.*.*.mca"):
        _, rx, rz, _ = path.name.split(".")
        data = path.read_bytes()
        for i in range(1024):
            start = int.from_bytes(data[4*i:4*i+3], "big") * 4096
            if not start:
                continue
            if start < 8192 or start + 5 > len(data) or data[start + 4] != 2:
                raise ValueError(f"Unsupported chunk record {path} slot {i}")
            size = int.from_bytes(data[start:start + 4], "big")
            if size < 2 or start + 4 + size > len(data):
                raise ValueError(f"Truncated chunk record {path} slot {i}")
            raw = zlib.decompress(data[start + 5:start + 4 + size])
            # NeoForge often writes Status as the first tag. Fall back for any other tag order.
            if raw.startswith(b"\x0a\x00\x00\x08\x00\x06Status"):
                length = int.from_bytes(raw[12:14], "big")
                status = raw[14:14 + length].decode("utf8")
            else:
                import nbtlib

                status = str(nbtlib.File.parse(io.BytesIO(raw))["Status"])
            result[32 * int(rx) + i % 32, 32 * int(rz) + i // 32] = status
    return result


def terrain(before, after, log):
    if not all(before.get((x, z)) == "minecraft:full" for x in range(107, 122) for z in range(425, 440)):
        raise ValueError("Expected the entire radius-7 starting square")
    changes = Counter((before.get(p), after.get(p)) for p in before.keys() | after.keys()
                      if before.get(p) != after.get(p))
    counts = re.findall(r"ARRIVAL server loadsBefore=(\d+) newBefore=(\d+) loadsDuring=(\d+) newDuring=(\d+)", log)
    if len(counts) != 1:
        raise ValueError("Missing or duplicate server chunk-load counts")
    loaded, fresh, during, generated = map(int, counts[0])
    print(f"Server loads before login {loaded}, during visit {during}, new {fresh}/{generated}")
    print("Saved overworld statuses", Counter(after.values()), "changes", changes)
    if loaded < 81 or fresh or generated or changes:
        raise ValueError("Cannot isolate the visit from server generation")


def steady(log):
    """Reject movement on any client tick, including between the three window ends."""
    rows = re.findall(r"ARRIVAL hold settled=(\d+) inputs=(\d+) movedTicks=(\d+) firstMoveMs=(-?\d+) "
                      r"driftMm=(\d+) turnDeg=(\d+)", log)
    if len(rows) != 1:
        raise ValueError("Missing or duplicate spectator hold record")
    settled, inputs, moved, first, drift, turn = map(int, rows[0])
    print("Blocked desktop input events or held-key ticks:", inputs)
    if settled != 1 or moved or first != -1 or drift or turn:
        raise ValueError(f"Spectator did not hold still. Settled {settled}, moved on {moved} ticks from "
                         f"{first} ms, up to {drift} mm and {turn} degrees")


def details(log, sky):
    if f"ARRIVAL start skyControl={str(sky).lower()}" not in log:
        raise ValueError("Wrong camera mode")
    rows = [dict((k, int(v)) for k, v in re.findall(r"(\w+)=(-?\d+)", line))
            for line in log.splitlines() if "DETAIL frame=" in line]
    initial = trace(log)
    if len(rows) < len(initial):
        raise ValueError("Incomplete render trace")
    if any(row.keys() != FIELDS for row in rows):
        raise ValueError("Trace fields differ from the current observer")
    previous = end = angles = 0
    for i, row in enumerate(rows):
        stamps = [row[key] for key in STAGES if row[key] != -1]
        if (row["frame"] <= previous or row["startUs"] < end or row["angles"] < angles
                or (row["pitch"] != -999 and row["angles"] == angles)
                or len({row[k] == -999 for k in ("pitch", "yaw", "sourcePitch", "sourceYaw")}) != 1
                or not stamps or stamps != sorted(stamps)
                or stamps[0] < 0 or stamps[-1] > row["gapUs"] or row["tickUs"] < 0
                or row["loads"] < 0 or row["cpuUs"] < -1):
            raise ValueError(f"Invalid render interval {row}")
        if i < 60:
            if tuple(row[k] for k in ("frame", "startUs", "gapUs", "pre", "sky", "solid", "end", "loads")) != initial[i]:
                raise ValueError("Disagreement between frame logs")
        elif row["gapUs"] < 50000:
            raise ValueError("Expected a late hitch")
        previous = row["frame"]
        end = row["startUs"] + row["gapUs"]
        angles = row["angles"]
    rendered = [r for r in rows if r["pitch"] != -999]
    views = {(r["pitch"], r["yaw"]) for r in rendered}
    if views != {(-90 if sky else 29, 0)}:
        raise ValueError(f"Unexpected rendered camera pitch and yaw {views}")
    # The saved player rotation can arrive late. It must settle, independently of the override.
    late = [r["frame"] for r in rendered if (r["sourcePitch"], r["sourceYaw"]) != (29, 0)]
    if late and (late[-1] >= 60 or late[-1] == rendered[-1]["frame"]):
        raise ValueError(f"Player rotation did not settle, last wrong in frame {late[-1]}")
    print("Retained frames before player rotation settled:", len(late))
    expected = sum(map(int, re.findall(r"ARRIVAL window=.*?over50Ms=(\d+)", log)))
    if not sum(r["gapUs"] > 50000 for r in rows) <= expected <= sum(r["gapUs"] >= 50000 for r in rows):
        raise ValueError("Slow frames missing from trace")
    return rows


def summarize(rows):
    for a, b in (("entities", "blockEntities"), ("pre", "end")):
        intervals = [(r[b] - r[a], r["frame"]) for r in rows if r[a] >= 0 and r[b] >= 0]
        if not intervals:
            raise ValueError(f"No {a}-{b} intervals")
        duration, frame = max(intervals)
        print(f"Peak retained {a}-{b} span {duration/1000:.1f} ms in frame {frame}")
    for row in sorted(rows, key=lambda r: -r["gapUs"])[:5]:
        spans = {}
        last, label = 0, "previous"
        for key in (*STAGES, "gapUs"):
            if row[key] == -1:
                continue
            spans[f"{label}-{key}"] = row[key] - last
            last, label = row[key], key
        longest = max(spans, key=spans.get)
        print(f"Frame {row['frame']}  {row['gapUs']/1000:.1f} ms  {row['loads']} loads  "
              f"CPU {row['cpuUs']/1000:.1f} ms  ticks {row['tickUs']/1000:.1f} ms  "
              f"longest {longest} {spans[longest]/1000:.1f} ms")


def visit(reference, server, sky):
    print(server)
    run = read_run(server, reference, "normal")
    verify_links(server / "world")
    terrain(statuses(reference), statuses(server / "world"), (server / "logs/latest.log").read_text(encoding="utf8"))
    client = server.with_name(server.name + "Client")
    log = (client / "logs/latest.log").read_text(encoding="utf8")
    steady(log)
    summarize(details(log, sky))
    return run


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("vehicle", type=Path)
    parser.add_argument("sky", type=Path)
    args = parser.parse_args()
    match(visit(args.reference, args.vehicle, False), visit(args.reference, args.sky, True))
    print("PASS matched camera comparison")
