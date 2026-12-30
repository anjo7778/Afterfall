import json, re, sys
from pathlib import Path

def require(ok):
    if not ok:
        raise ValueError()

def aggregate(line, prefix):
    require(line.startswith(prefix))
    data = json.loads(line[len(prefix):])
    require(isinstance(data, dict) and prefix + json.dumps(data, sort_keys=True, separators=(",", ":")) == line)
    return data

def counts(values, keys, limit=12):
    require(type(values) is dict and set(values) == set(keys.split()))
    require(all(type(n) is int and 0 <= n <= limit for n in values.values()))

def screen(edge, data):
    require(set(edge) == {"context", "dry_shared_sun", "groups", "window"})
    require(set(data) == set(("status owner_refs births incoming_visitors ground routes best_shared "
                              "shared_sun dry_shared_sun outcomes peak_on_admission sky_on_admission "
                              "cancelled_init exposure saved clean_exit").split()))
    for key in ("owner_refs", "incoming_visitors", "best_shared", "shared_sun", "dry_shared_sun",
                "peak_on_admission", "sky_on_admission", "cancelled_init", "saved", "clean_exit"):
        require(type(data[key]) is int and 0 <= data[key] <= 1110)
    require(type(edge["context"]) is int and type(edge["dry_shared_sun"]) is int)
    counts(data["exposure"], "witnesses best nonadult_or_mounted head_item fire sensitive "
           "lost_ticks gap_ticks unsuitable_ticks shade_ticks", 12 * 1110)
    counts(data["outcomes"], "TOTAL_CAP SKY_CAP NO_FINALIST SPAWN_VETO JOIN_VETO NO_JOIN NOT_ADDED LIVE")
    counts(data["births"], "shared noncity other_city city_without_owner_refs")
    live = data["outcomes"]["LIVE"]
    require(sum(data["births"].values()) == live)
    require(set(data["ground"]) == set(data["routes"]) == set(data["births"]))
    floors = "GRAY LIGHT_GRAY ANDESITE PLANKS GRASS DIRT STONE OTHER"
    for kind, total in data["births"].items():
        ground, route = data["ground"][kind], data["routes"][kind]
        counts(route, "DRY PARTIAL UNKNOWN")
        require(type(ground) is dict and set(ground) <= set(floors.split()))
        require(all(type(n) is int and 1 <= n <= 12 for n in ground.values()))
        require(sum(ground.values()) == sum(route.values()) == total)
    w = edge["window"]
    counts(w, "waiting_offers ready_offers failed_offers pre_capture_births ready_births "
           "same_y_shared same_y_ready same_y_road_matches protected_matches")
    require(w["waiting_offers"] + w["ready_offers"] + w["failed_offers"] == 12)
    require(not (w["ready_offers"] and w["failed_offers"]))
    require(w["pre_capture_births"] + w["ready_births"] == live)
    require(w["pre_capture_births"] <= 12 - w["ready_offers"])
    require(w["same_y_ready"] <= w["ready_births"] <= w["ready_offers"])
    require(w["protected_matches"] <= w["same_y_road_matches"] <= w["same_y_ready"]
            <= w["same_y_shared"] <= data["births"]["shared"])
    require(w["same_y_road_matches"] == edge["context"] and w["protected_matches"] == edge["dry_shared_sun"])
    rejected = {"UNSHARED", "OTHER_Y", "OFF_RING", "UNBOUND", "NO_ROW", "INVALID_ROW",
                "UNAVAILABLE", "CHANGED", "SPLIT_START"}
    groups = edge["groups"]
    require(type(groups) is dict and len(groups) <= 12)
    total = matches = protected = 0
    for name, pair in groups.items():
        require(type(pair) is list and len(pair) == 2 and all(type(n) is int for n in pair))
        n, qualified = pair
        require(1 <= n <= 12 and 0 <= qualified <= n)
        total += n
        if name in rejected:
            require(qualified == 0)
        else:
            parts = name.split(" ")
            require(len(parts) == 6 and parts[0] in ("X", "Z", "XZ", "X_NEG_Z"))
            require(all(f in floors.split() for f in parts[1:]))
            matches += n
            protected += qualified
    require(total == live and matches == edge["context"] and protected == edge["dry_shared_sun"])

def screen_acquisition(a):
    reasons = ("OUTSIDE EXCLUDED PRETARGET CONTACT EXTERNAL NOISE GAP DAMAGE OTHER_TARGET "
               "LOST UNSUPPORTED INACTIVE CLOSED STALLED MISSING UNLOCKED SHORT")
    small = ("offers live shared fire sensitive saved clean_exit locked locked_visible locked_ranged "
             "locked_both locked_unknown closing closing_visible_in_range same_body_sun opportunities_without_lock")
    samples = "observed visible ranged opportunity sight_unknown"
    arrays = {"horizontal": 4, "spatial": 4, "elevation": 3}
    require(set(a) == set((small + " " + samples + " status reasons").split()) | set(arrays))
    counts(a["reasons"], reasons)
    counts({k: a[k] for k in small.split()}, small)
    counts({k: a[k] for k in samples.split()}, samples, 12 * 113)
    require(a["status"] in ("COMPLETE", "SESSION", "DEAD", "HURT", "MOVED", "INVALID_OWNER"))
    require(a["saved"] == a["clean_exit"] == 1 and a["shared"] <= a["live"] <= a["offers"])
    require(a["reasons"]["OUTSIDE"] == a["live"] - a["shared"])
    require(sum(a["reasons"].values()) == a["live"])
    require(a["closing"] == a["reasons"]["CLOSED"] and a["fire"] <= a["live"] and a["sensitive"] <= a["live"])
    require(a["same_body_sun"] <= a["closing"] <= a["locked"] <= a["shared"])
    for key, size in arrays.items():
        values = a[key]
        require(type(values) is list and len(values) == size)
        require(all(type(x) is int and 0 <= x <= 12 for x in values) and sum(values) == a["locked"])
    for visible, ranged, both, missing, total in (
            ("visible", "ranged", "opportunity", "sight_unknown", "observed"),
            ("locked_visible", "locked_ranged", "locked_both", "locked_unknown", "locked")):
        require(a[both] <= min(a[visible], a[ranged]) and a[visible] + a[missing] <= a[total])
        require(a[visible] + a[ranged] - a[both] <= a[total])
    # Every lock used one joint sample. Its removal must leave a possible observation table.
    n, visible, ranged, both, missing = (
        a[all_samples] - a[locks] for all_samples, locks in (
            ("observed", "locked"), ("visible", "locked_visible"), ("ranged", "locked_ranged"),
            ("opportunity", "locked_both"), ("sight_unknown", "locked_unknown")))
    require(0 <= missing and 0 <= visible <= n - missing and 0 <= both <= min(visible, ranged))
    require(visible + ranged - both <= n)
    require(2*a["locked"] <= a["observed"] <= 113*a["shared"])
    require(a["locked_both"] + a["opportunities_without_lock"] <= a["opportunity"])
    require(a["opportunities_without_lock"] <= a["reasons"]["UNLOCKED"])
    require(a["closing_visible_in_range"] <= min(a["closing"], a["locked_both"]))
    require(a["closing"] - a["closing_visible_in_range"] <= a["locked"] - a["locked_both"])

def main():
    path = Path(sys.argv[1])
    require(path.is_file() and not path.is_symlink() and path.stat().st_size <= 32768)
    lines = path.read_text(encoding="utf-8").splitlines()
    if not lines or not lines[0].startswith("AF_ACQUISITION "):
        for category, pattern in (
            ("compile", r"Failed task compile|Observer compiler error"),
            ("package", r"Failed task (?:jar|openObserverJar)|Expected both exact packaged inputs"),
            ("dependency", r"Mod archive|Mod identity|Pin mismatch|Missing approved mod"),
            ("shutdown", r"Wrong save|Execution or shutdown gate|Failed session or save|Missing ordered observation|Invalid save record"),
            ("observer", r"Failed observation|Observer stage line|Wrong distance"),
            ("client", r"Failed task runClient|Client command exit"),
        ):
            if any(re.match(pattern, line) for line in lines):
                print("AF_ACQUISITION_FAILURE " + category)
                break
        sys.exit(1)
    aggregate_line = lines[0]
    a = aggregate(aggregate_line, "AF_ACQUISITION ")
    screen_acquisition(a)
    if a["status"] != "COMPLETE":
        require(sys.argv[2] == "1" and lines[1:] == ["AF_ACQUISITION_INTERRUPTED"])
        print(lines[0])
        sys.exit(1)
    if sys.argv[2] != "0" and lines[-1] == "AF_ACQUISITION_PASS":
        raise SystemExit("AF_ACQUISITION_HOLD exit")
    require(a["offers"] == 12)
    lines = lines[1:]
    require(len(lines) in (3, 4))
    edge = aggregate(lines[0], "AF_EDGE_COUNTS ")
    data = aggregate(lines[1], "AF_DISTRICT_SUMMARY ")
    status = data["status"]
    require(status in ("unsafe", "outside_city", "no_admissions", "no_shared_birth",
                       "no_shared_sun", "no_dry_witness", "district_witness"))
    require(data["saved"] == data["clean_exit"] == 1)
    require(sum(data["outcomes"].values()) == 12)
    require(0 <= edge["dry_shared_sun"] <= edge["context"] <= data["births"]["shared"] <= 12)
    require(edge["dry_shared_sun"] <= data["dry_shared_sun"])
    # The pinned observer constructs both records from enumerated groups and counts.
    require(all(re.fullmatch(r'[a-zA-Z0-9_ {}":,\[\]]+', line) for line in lines[:2]))
    screen(edge, data)
    require(a["live"] == data["outcomes"]["LIVE"] and a["shared"] == data["births"]["shared"])
    require(a["fire"] == data["exposure"]["fire"] and a["sensitive"] == data["exposure"]["sensitive"])
    require(a["same_body_sun"] <= data["dry_shared_sun"])
    if status != "district_witness":
        require(sys.argv[2] == "1" and lines[2:] == ["No qualifying protected ZCT district birth"])
        print("\n".join([aggregate_line, *lines[:2]]))
        print("AF_ACQUISITION_FAILURE district")
        sys.exit(1)
    require(data["exposure"]["fire"] == data["exposure"]["sensitive"] == 0)
    require(data["dry_shared_sun"] > 0 and data["best_shared"] >= 210)
    require(lines[2] == "AF_DISTRICT_PASS")
    if lines[3:] == ["AF_ACQUISITION_UNPROVEN"]:
        require(sys.argv[2] == "1" and a["closing_visible_in_range"] == 0)
        print("\n".join([aggregate_line, *lines[:2]]))
        raise SystemExit("AF_ACQUISITION_UNPROVEN")
    require(sys.argv[2] == "0" and lines[3:] == ["AF_ACQUISITION_PASS"])
    if a["closing_visible_in_range"] == 0:
        raise SystemExit("AF_ACQUISITION_HOLD sight")
    print("\n".join([aggregate_line, *lines[:2]]))
    print("AF_DISTRICT_PASS")
    print("AF_ACQUISITION_PASS")

if __name__ == "__main__":
    try:
        main()
    except (KeyError, TypeError, ValueError, IndexError, OSError):
        raise SystemExit("AF_ACQUISITION_HOLD evidence") from None
