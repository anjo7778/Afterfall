"""Runner-only observer adapter. No I/O. Return a status and counts, never input lines or locations."""
import re


def require(ok, problem):
    if not ok:
        raise ValueError("Arrival evidence rejected: " + problem)


HOST = "AF_ARRIVAL_HOST "
WATCH = "AF_ARRIVAL "
CURB = "AF_CURB "
SAVE = "All dimensions are saved"
ARRIVAL = (r"arrival seed=3770 x=(-?\d+) y=(-?\d+) z=(-?\d+) "
           r"spawn=(-?\d+),(-?\d+),(-?\d+) radius=10")
SEARCH = r"search state=(FOUND|NONE|LOST) centers=(\d+) reads=(\d+) without_city=(\d+) site=(.+)"
SITE = r"Site\[x=(-?\d+), y=(-?\d+), z=(-?\d+), heading=([XZ]), city=\[([^\]]+)\]\]"
ARM = r"ARMED tick=(\d+) seen=(\d+) overlap=([1-6]) owner_city=\[([^\]]+)\]"
FATAL = (r"(?im)\bFATAL\b|failed (?:chunk|level|world|player data) save|crash report (?:has been saved|saved|written)"
         r"|(?:couldn.t|could not|failed to|could not successfully) sav(?:e|ing)\b"
         r"|(?:error|exception) (?:when |while )?saving\b|encountered an unexpected exception|mixin apply failed")


def fields(pattern, value, name):
    match = re.fullmatch(pattern, value)
    require(match, name)
    return match.groups()


def references(value):
    refs = value.split(", ")
    require(1 <= len(refs) <= 64 and len(set(refs)) == len(refs)
            and all(re.fullmatch(r"zct_cities:[a-z0-9._/-]+@-?\d{1,20}", item) for item in refs),
            "city references")
    return set(refs)


def search(rows, expected):
    arrival = tuple(map(int, fields(ARRIVAL, rows[0], "first arrival")))
    home = arrival[:3]
    sx, sy, sz = arrival[3:]
    state, centers, reads, missing, site = fields(SEARCH, rows[1], "survey")
    centers, reads, missing = map(int, (centers, reads, missing))
    require(state == expected and 0 <= centers <= 8281 and 1 <= reads <= 24025
            and 0 <= missing <= 12 * (centers + 1), "search bounds")
    counts = dict(centers_done=centers, surface_reads=reads, without_shared_street_reference=missing)
    if state == "NONE":
        require(centers == 8281 and site == "null", "partial empty search")
        x, y, z = home
        require(rows[2] == f"result=no_site no street fits around {x}, {y}, {z}", "empty result")
        return counts, set(), None
    # FOUND returns before the loop increments its zero-based cursor.
    require(centers < 8281, "found index")
    x, y, z, heading, city = fields(SITE, site, "frozen street")
    x, y, z = map(int, (x, y, z))
    day, feet = fields(r"result=verified time=(\d+) feet=\[(.+)\]", rows[2], "host handoff")
    positions = [(x + i * (heading == "X"), y, z + i * (heading == "Z")) for i in range(6)]
    expected_feet = ", ".join(f"BlockPos{{x={a}, y={b}, z={c}}}" for a, b, c in positions)
    require(feet == expected_feet and y == home[1]
            and all(28**2 <= (a-home[0])**2 + (c-home[2])**2 <= 45**2 for a, _, c in positions),
            "six submitted feet")
    # The host compares the block center of shared spawn with the foot-plane center of the lane.
    # Double coordinates to preserve its exact half-block offset and strict less-than cutoff.
    require(all((2*(a-sx))**2 + (2*(b-sy)-1)**2 + (2*(c-sz))**2 >= 48**2
                for a, b, c in positions), "shared spawn clearance")
    return counts, references(city), int(day)


def assess(log: str, *, returncode: int, clean: bool, street_summary) -> dict:
    """Call once on latest.log. The supervisor supplies verified process/file gates and the pinned summarize."""
    require(type(returncode) is int and type(clean) is bool, "runner gates")
    rows = []
    for line in log.splitlines():
        present = [token for token in (HOST, WATCH, CURB, SAVE) if token in line]
        if not present:
            continue
        require(len(present) == 1 and line.count(present[0]) == 1, "overlapping markers")
        token = present[0]
        rows.append((token, line.partition(token)[2].strip()))
    host = [value for token, value in rows if token == HOST]
    watch = [value for token, value in rows if token == WATCH]
    curb = [value for token, value in rows if token == CURB]
    require(host, "missing host evidence")
    if not curb and (not watch or watch == ["REJECTED"]):
        # The pinned host disconnects and deliberately throws on an unarmed outcome.
        # Repeated stack-trace echoes of that exception are never independent result rows.
        terminal = [v for v in host if v.startswith("ended without a handover, ")]
        direct = [v for v in host if v not in terminal]
        require(returncode != 0 or not clean, "clean unarmed exit")
        if watch:
            require(len(direct) == 3 and not terminal and direct[0].startswith("arrival ")
                    and direct[1].startswith("search state=FOUND ")
                    and direct[2].startswith("result=verified "), "rejected handoff")
            return dict(status="handoff_rejected", passed=False)
        if any("result=no_site" in v for v in host):
            require(len(direct) == 3 and all(v == "ended without a handover, " + direct[2]
                                            for v in terminal), "mixed no-site result")
            counts, _, _ = search(direct, "NONE")
            return dict(status="no_site", passed=False, counts=counts)
        require(any(v.startswith("result=incomplete ") for v in direct)
                and all(v.startswith(("arrival ", "search state=LOST ", "search state=FOUND ",
                                      "result=incomplete ")) for v in direct)
                and all(v.startswith("ended without a handover, result=incomplete ") for v in terminal),
                "unknown or mixed early termination")
        if any(v.startswith("result=incomplete no clear day at time ") for v in direct):
            require(len(direct) == 3 and direct[0].startswith("arrival ")
                    and direct[1].startswith("search state=FOUND ")
                    and re.fullmatch(r"result=incomplete no clear day at time \d+", direct[2]),
                    "inconsistent daylight stop")
            return dict(status="incomplete", passed=False, counts={"clear_day_unavailable": 1})
        return dict(status="incomplete", passed=False)

    require(returncode == 0 and clean and not re.search(FATAL, log), "failed process or save")
    require(len(host) == 3 and len(watch) == 3 and watch[-1] == "CLOSED" and curb
            and [token for token, _ in rows] == [HOST]*3 + [WATCH]*2 + [CURB]*len(curb) + [SAVE, WATCH],
            "host, arm, observation, save and shutdown order")
    counts, street, day = search(host, "FOUND")
    tick, seen, overlap, ids = fields(ARM, watch[0], "arm")
    tick, seen, overlap = map(int, (tick, seen, overlap))
    require(street & references(ids), "owner outside frozen street context")
    ticks, extra = map(int, fields(r"WAIT ticks=(\d+) extra=(\d+)", watch[1], "wait"))
    start, width, measured, early = map(int, fields(r"BEGIN (\d+) (\d+) (\d+) (\d+)", curb[0], "begin"))
    steps = counts["centers_done"] // 128 + 1
    require(20 + steps + 2 <= seen <= 2401 + steps + 2 and day == tick and tick >= seen - 1
            and start == (tick // 100 + 1) * 100 and ticks == seen + start - tick - 1
            and ticks <= 2567 and width == 6 and measured == overlap, "survey timing or mask")
    # Count possible scheduler boundaries in each disjoint part of the wait, including the arm tick.
    first_wait = start - ticks
    cut = min(start, first_wait + 900)
    def boundaries(a, b):
        return (b - 1) // 100 - (a - 1) // 100
    require(early <= boundaries(first_wait, cut) and extra <= boundaries(cut, start), "early admission counts")

    stats = street_summary(log)
    require(stats["mask_cells"] == 6 and stats["focus_in_range"] == overlap and stats["pre_admissions"] == early
            and stats["road_births"] == stats["lane_births"] and stats["other_road_births"] == 0
            and all(v.split()[3] == v.split()[4] for v in curb if v.startswith("AT ")), "lane identity")
    counts.update(stats)
    counts.update(pre_admissions=early + extra, extra_wait_admissions=extra, wait_ticks=ticks)
    if not counts["admissions"]:
        status = "no_admissions"
    elif not counts["lane_births"]:
        status = "zero_lane_births"
    elif not counts["lane_dry_protected_births"]:
        status = "lane_birth_without_full_witness"
    else:
        status = "street_witness"
    return dict(status=status, passed=status == "street_witness", counts=counts)
