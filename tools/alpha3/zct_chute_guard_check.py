"""Judge the prototype chute guard in the full ZCT profile with the original long teleports.

Each visit must show that a new chute really was out of reach before its first tick, that only the chutes were dropped, and
that client and server were whole after the return. Reads the captured console log. LongTravel writes the records.
The strict gun check, the blood pack check and the fuel verdict judge the saves by themselves.
Exit 0 pass, 1 failure, 2 no exposure or missing evidence.
"""
import argparse
from pathlib import Path
import re

import chute_fault_report
import reopen_check

RECORD = re.compile(r"AF_LONG_TRAVEL (first|later) pass=(\d+) trip=(\d+) kind=(\w+) reach=(\w+) chutes=(\d+) others=(\d+)")
LOOK = re.compile(r"AF_LONG_TRAVEL (client|server) pass=(\d+) moment=(\w+) (chunk=.*)")
WAIT = re.compile(r"AF_LONG_TRAVEL (waiting|ready|settling|settled|back) pass=(\d+) (ticks=.*)")
QUIET = 40
CHANGE = re.compile(r"AF_LONG_TRAVEL (changed|kind|block) side=(client|server) pass=(\d+) (.*)")
STOPPED = re.compile(r"AF_LONG_TRAVEL failed .*")
DROPPED = re.compile(r"AF_CHUTE_GUARD dropped pos=(\S+)")
CHUTE = "1911,70,6925"
KINDS = {1: "outbound", 2: "outbound", 3: "outbound", 4: "return"}


def check_trips(visit, rows):
    """Every trip has its own number, one first and one later record. Return failures, missing evidence and exposures."""
    failures, review, exposed = [], [], 0
    if [(when, trip, kind) for when, trip, kind, *_ in rows] != [
            (when, trip, kind) for trip, kind in KINDS.items() for when in ("first", "later")]:
        return [], [f"visit {visit}: trips are missing, repeated or out of order"], 0
    for start, end in zip(rows[::2], rows[1::2]):
        trip, kind = start[1:3]
        (reach, chutes, others), after = start[3:], end[3:]
        place = f"visit {visit}, trip {trip}, {kind}: "
        if not chutes:
            failures.append(place + "the new chunk held no chute")
        if after[2] != others:
            failures.append(place + f"other block entities changed from {others} to {after[2]}")
        if kind == "return":
            if not reach or after[:2] != (True, chutes):
                failures.append(place + "the chunk or its chutes did not come back")
        elif after[:2] != (False, 0):
            failures.append(place + "a chute was kept out of reach, or the chunk came back")
        else:
            exposed += not reach
    if not exposed:
        review.append(f"visit {visit}: no new chute was out of reach before its first tick, so the guard was not tried")
    return failures, review, exposed


def check_looks(visit, looks):
    """Compare the whole chunk before and after the trips, on both sides."""
    wanted = [(side, moment) for side in ("client", "server") for moment in ("baseline", "returned")]
    if absent := [key for key in wanted if len(looks.get(key, [])) != 1]:
        return [], [f"visit {visit}: not exactly one description for {absent}"]
    found = {key: dict(part.split("=", 1) for part in looks[key][0].split()) for key in wanted}
    missing = [key for key in wanted if found[key]["chunk"] != "found"]
    failures = [f"visit {visit}: the chute's chunk was missing in a description, {side} {moment}" for side, moment in missing]
    for key in missing:
        del found[key]  # Already a failure. The other descriptions are still compared.
    for (side, moment), look in found.items():
        if chute_fault_report.CHUTE not in look["chute"] or look["entity"] != chute_fault_report.CHUTE:
            failures.append(f"visit {visit}: no whole chute on the {side}, {moment}")
    for side in ("client", "server"):
        before, after = found.get((side, "baseline")), found.get((side, "returned"))
        if before and after and (changed := [key for key in before if before[key] != after.get(key)]):
            failures.append(f"visit {visit}: {changed} changed on the {side}")
    client, server = found.get(("client", "returned")), found.get(("server", "returned"))
    if client and server and client["blocks"] != server["blocks"]:
        failures.append(f"visit {visit}: client and server blocks differ after the return")
    return failures, []


def check_changes(visit, looks, changes):
    """The list of changed blocks must exist and fit the hashes. It explains a failure and never replaces or excuses one."""
    review = []
    for side in ("server", "client"):
        texts = [looks.get((side, moment), []) for moment in ("baseline", "returned")]
        if any(len(text) != 1 or not text[0].startswith("chunk=found") for text in texts):
            continue  # check_looks reports this.
        before, after = (re.search(r"blocks=(\S+)", text[0])[1] for text in texts)
        rows = [text for what, where, text in changes if (what, where) == ("changed", side)]
        numbers = re.match(r"total=(\d+) listed=(\d+) ", rows[0]) if len(rows) == 1 else None
        listed = sum((what, where) == ("block", side) for what, where, _ in changes)
        if not numbers or (int(numbers[1]) == 0) != (before == after) or int(numbers[2]) != listed:
            review.append(f"visit {visit}: the list of changed blocks on the {side} is missing or does not fit its descriptions")
    return review


def check_settled(visit, log, waits):
    """The first description must come after the fluids around the chute had come to rest by themselves."""
    texts = [text for what, number, text in waits if (what, number) == ("settled", visit)]
    state = re.search(r" quiet=(\d+) fluids=0 ", texts[0]) if len(texts) == 1 else None
    settled, described = (log.find(f"AF_LONG_TRAVEL {text} ") for text in (
        f"settled pass={visit}", f"server pass={visit} moment=baseline"))
    if not state or int(state[1]) < QUIET or described < settled:
        return [f"visit {visit}: no proof that the fluids had settled before the first description"]
    return []


def check(log, code):
    failures, review = [], []
    if code or chute_fault_report.FAULT.search(log):
        failures.append(f"the client failed with the guard, exit {code}")
    if stopped := STOPPED.search(log):
        failures.append(stopped[0])
    rows, looks = {}, {}
    for when, visit, trip, kind, reach, chutes, others in RECORD.findall(log):
        rows.setdefault(int(visit), []).append((when, int(trip), kind, reach == "true", int(chutes), int(others)))
    for side, visit, moment, text in LOOK.findall(log):
        looks.setdefault(int(visit), {}).setdefault((side, moment), []).append(text)
    waits = [(what, int(visit), text) for what, visit, text in WAIT.findall(log)]
    listed = None  # The first visit with changed blocks. Its positions are printed, those of later visits stay in the log.
    for visit in range(1, reopen_check.PASSES + 1):
        changes = [(what, side, text) for what, side, number, text in CHANGE.findall(log) if int(number) == visit]
        if listed is None and any(what == "block" for what, *_ in changes):
            listed = visit
        for what, side, text in changes:
            if what != "block" or visit == listed:
                print(f"Visit {visit} {side} {what}: {text}")
        review += check_changes(visit, looks.get(visit, {}), changes)
        # The raw evidence is always shown, so that a failure can be read without the whole log.
        for what, _, text in (wait for wait in waits if wait[1] == visit):
            print(f"Visit {visit} {what}: {text}")
        for (side, moment), texts in looks.get(visit, {}).items():
            for text in texts:
                print(f"Visit {visit} {side} {moment}: {text}")
        if [wait[:2] for wait in waits].count(("ready", visit)) != 1:
            review.append(f"visit {visit}: not exactly one record that the chute's chunk was ready")
        review += check_settled(visit, log, waits)
        seen = rows.get(visit, [])
        trips = check_trips(visit, [row for row in seen if row[2] in KINDS.values()])
        natural = sum(row[2] == "visit" and not row[3] and row[4] > 0 for row in seen)
        print(f"Visit {visit}: {trips[2]} of 3 controlled trips exposed a new chute, and {natural} of the visit's own teleports")
        for result in (trips, check_looks(visit, looks.get(visit, {}))):
            failures += result[0]
            review += result[1]
    dropped = DROPPED.findall(log)
    print(f"Client chutes dropped: {len(dropped)} at {sorted(set(dropped))}")
    if CHUTE not in dropped:
        review.append("the guard never acted on the known chute")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Captured console log, not latest.log")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    if not args.log.is_file():
        print(f"INCOMPLETE No log at {args.log}")
        return 2
    failures, review = check(args.log.read_text(encoding="utf8", errors="replace"), args.exit)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures or review:
        return 1 if failures else 2
    print("PASS the guard held in three visits of the full profile. It is still a prototype, and no production decision")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
