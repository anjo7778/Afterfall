"""Parse the observer's in-memory transcript. The host owns exit, save, package and ZCT checks."""
from collections import Counter
import re


def require(condition, reason):
    if not condition:
        raise ValueError("Calvale observation failed " + reason)


def summarize(log: str) -> dict[str, int]:
    """Return screened counts only. Zero street births is a valid observation, never a positive witness."""
    prefix, saved = "AF_CURB ", "All dimensions are saved"
    require(log.count(saved) == 1 and log.rfind(prefix) < log.index(saved), "save order")
    rows = [line.partition(prefix)[2].strip() for line in log.splitlines() if prefix in line]
    require(len(rows) == log.count(prefix), "overlapping rows")
    cursor = 0

    def row(label, size):
        nonlocal cursor
        require(cursor < len(rows), "missing " + label)
        parts = rows[cursor].split()
        cursor += 1
        require(len(parts) == size + 1 and parts[0] == label, "sequence at " + label)
        return parts[1:]

    def number(value, limit):
        require(re.fullmatch(r"0|[1-9][0-9]{0,17}", value) and int(value) <= limit, "numeric bounds")
        return int(value)

    start, width, overlap, early = row("BEGIN", 4)
    start = number(start, 10**17)
    width, overlap = number(width, 136), number(overlap, 6)
    require(start > 0 and start % 100 == 0 and width >= 6 and overlap > 0, "lane or clock")
    stats = Counter(mask_cells=width, focus_in_range=overlap, pre_admissions=number(early, 10))
    admitted = road_births = lane_births = dry = 0
    road_seen = lane_seen = road_later = lane_later = 0
    live_samples = Counter()
    absent = {i: [] for i in range(12)}
    states = {"FULL", "QUIET", "LIVE", "VETO", "NO_JOIN", "MISSING"}
    surfaces = {"LANE", "ROAD", "LOW", "BAND", "HIGH"}
    paths = {"DRY", "PARTIAL", "UNKNOWN"}

    # Match the exact interleaving. Each bit denotes one of twelve immutable admission slots.
    for offset in range(0, 1311, 20):
        arrival = 0
        if offset <= 1100 and offset % 100 == 0:
            slot = offset // 100
            index, tick, a, b, c, d, state, flags, birth, path = row("SLOT", 10)
            require(index == str(slot) and tick == str(start + offset), "boundary")
            total, exposed, after, sky = (number(x, 25) for x in (a, b, c, d))
            flags = number(flags, 7)
            full = total >= 24 or exposed >= 6
            require(exposed <= total and sky <= after and state in states, "census")
            require((state == "FULL") == full, "pre-cap conflict")
            require((state == "VETO") == bool(flags & 6), "veto evidence")
            if state in ("FULL", "QUIET"):
                require(flags == 0, "unscheduled finalization")
            if flags & 1:
                stats["init_cancelled"] += 1
            stats[state.lower()] += 1
            if state == "LIVE":
                require(1 <= sky <= 6 and after <= 24 and birth in surfaces and path in paths, "admission")
                arrival = 1 << slot
                admitted |= arrival
                if birth in ("ROAD", "LANE"):
                    road_births |= arrival
                if birth == "LANE":
                    lane_births |= arrival
                if path == "DRY":
                    dry |= arrival
                stats[birth.lower()] += 1
                stats[path.lower()] += 1
                stats["join_peak"] = max(stats["join_peak"], after)
                stats["join_sky_peak"] = max(stats["join_sky_peak"], sky)
            else:
                require(birth == "NONE" and path == "NONE", "phantom admission")

        when, alive, road, lane = row("AT", 4)
        alive, road, lane = (number(x, 4095) for x in (alive, road, lane))
        require(when == str(offset) and not alive & ~admitted and not road & ~alive and not lane & ~road,
                "cohort or occupancy")
        require(alive & arrival == arrival and not (road & arrival & ~road_births)
                and not (lane & arrival & ~lane_births), "birth sample")
        for slot in range(12):
            if alive & (1 << slot):
                live_samples[slot] += 1
            elif admitted & (1 << slot):
                absent[slot].append(offset)
        road_seen |= road
        lane_seen |= lane
        road_later |= road & ~arrival
        lane_later |= lane & ~arrival
        phase = "main" if offset <= 1100 else "tail"
        stats[phase + "_samples"] += 1
        for label, mask in (("road", road), ("lane", lane)):
            key = phase + "_" + label
            stats[key + "_occupied"] += bool(mask)
            stats[key + "_peak"] = max(stats[key + "_peak"], mask.bit_count())

    protected = 0
    for slot in range(12):
        if not (admitted & (1 << slot)):
            continue
        index, ticks, best, fire = row("LIGHT", 4)
        duration = 1311 - slot * 100
        ticks, best = number(ticks, duration), number(best, duration - 1)
        require(index == str(slot) and live_samples[slot] <= ticks <= duration - len(absent[slot]), "exposure identity")
        require(fire == "0", "fire observed, cause unresolved")
        cuts = [slot * 100, *absent[slot], 1311]
        require(best < ticks and best <= max(b - a - 1 for a, b in zip(cuts, cuts[1:])), "streak spans missing ticks")
        if best >= 210:
            protected |= 1 << slot

    elapsed, tail = row("END", 2)
    require(elapsed == "1311" and cursor == len(rows), "incomplete or repeated window")
    require(not stats["missing"], "join without confirmed insertion or observed veto")
    stats["tail_admissions"] = number(tail, 2)
    stats["scheduled_slots"] = 12
    stats["admissions"] = admitted.bit_count()
    stats["protected"] = protected.bit_count()
    stats["road_births"] = road_births.bit_count()
    stats["lane_births"] = lane_births.bit_count()
    for label, born, seen, later in (("road", road_births, road_seen, road_later),
                                     ("lane", lane_births, lane_seen, lane_later)):
        stats[label + "_visitors"] = seen.bit_count()
        stats[label + "_entered_later"] = (seen & ~born).bit_count()
        stats[label + "_born_seen_later"] = (later & born).bit_count()
        stats[label + "_dry_births"] = (born & dry).bit_count()
        stats[label + "_dry_protected_births"] = (born & dry & protected).bit_count()
        stats[label + "_dry_protected_seen_later"] = (born & dry & protected & later).bit_count()
    for key in states | surfaces | paths:
        stats.setdefault(key.lower(), 0)
    stats["other_road_births"] = stats.pop("road")
    stats.pop("lane")
    stats.pop("live")
    stats["selector_admissions_observed"] = int(bool(admitted))
    return dict(sorted(stats.items()))
