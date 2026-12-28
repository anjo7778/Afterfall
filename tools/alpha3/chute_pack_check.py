"""Judge the game of ChutePackCheck.java: the packaged guard must never remove a chute from a chunk that replaced an old one.

LOG EXIT    The captured console log and the exit code of the client.

Attempts 1 to 3 have the old and the new chunk in the client during the same tick, both with a chute at the same place.
Attempt 4 is the return from the Nether, where the whole client world was replaced.
Starts no game. Exit 0 pass, 1 failure, 2 the replacement was not tried or evidence is missing.
"""
import argparse
from pathlib import Path
import re

import chute_fault_report

OVERLAPS, LATER = 3, 20
RETURN = OVERLAPS + 1
PLACED = re.compile(r"AF_CHUTE_PACK placed pos=(\S+)")
EVENT = re.compile(
    r"AF_CHUTE_PACK before attempt=(?P<before>\d+) (?P<state>loads=\d+ distinct=\w+ old_chute=\w+ new_chute=\w+ reach=\w+)"
    r"|AF_CHUTE_GUARD dropped pos=(?P<dropped>\S+)"
    r"|AF_CHUTE_PACK after attempt=(?P<after>\d+) old_chute=(?P<old>\w+) new_same=(?P<same>\w+)"
    r"|AF_CHUTE_PACK later attempt=(?P<later>\d+) reach=(?P<reach>\w+) new_same=(?P<still>\w+) table_ticks=(?P<ticks>-?\d+)")
AWAY = re.compile(r"AF_CHUTE_PACK away dimension=(\S+) old_chute=(\w+)")
OVERLAP = "loads=2 distinct=true old_chute=true new_chute=true reach=true"
RETURNED = "loads=1 distinct=true old_chute=false new_chute=true reach=true"


def judge(log, code):
    failures, review = [], []
    if code or chute_fault_report.FAULT.search(log):
        failures.append(f"the client failed, exit {code}")
    place = PLACED.search(log)
    order, now, drops = [], None, 0  # The attempt whose guard tick is open, and what the guard dropped in it.
    for event in EVENT.finditer(log):
        if event["dropped"]:
            if place is None or event["dropped"] != place[1]:
                failures.append(f"the guard dropped something other than the placed chute, at {event['dropped']}")
            drops += 1
        elif event["before"]:
            now, drops = int(event["before"]), 0
            order.append(("before", now))
            if event["state"] != (RETURNED if now == RETURN else OVERLAP):
                review.append(f"attempt {now}: not the wanted replacement, {event['state']}")
        elif event["after"]:
            number = int(event["after"])
            order.append(("after", number))
            if event["same"] != "true":
                failures.append(f"attempt {number}: the guard removed the chute of the new chunk")
            if event["old"] != "false":
                failures.append(f"attempt {number}: the guard kept the chute of the old chunk")
            if now == number and drops != (0 if number == RETURN else 1):
                failures.append(f"attempt {number}: the guard dropped {drops} chutes in that tick")
            now = None
        else:
            number = int(event["later"])
            order.append(("later", number))
            if (event["reach"], event["still"]) != ("true", "true"):
                failures.append(f"attempt {number}: the new chunk or its chute was lost later")
            if int(event["ticks"]) != LATER:
                failures.append(f"attempt {number}: the other block entity ticked {event['ticks']} times instead of {LATER}")
    if order != [(kind, number) for number in range(1, RETURN + 1) for kind in ("before", "after", "later")]:
        review.append(f"expected {RETURN} complete attempts in order, found {order}")
    away = AWAY.findall(log)
    if len(away) != 1 or away[0][0] != "minecraft:the_nether":
        review.append(f"expected one record from the Nether, found {away}")
    elif away[0][1] != "false":
        failures.append("the guard kept the chute of the old world")
    if "AF_CHUTE_PACK server same=false" in log:
        failures.append("the server's chute changed")
    for text, problem in (("AF_CHUTE_PACK server same=", "the server's chute was not compared"),
                          (f"AF_CHUTE_PACK DONE attempts={RETURN}", "the run did not finish")):
        if text not in log:
            review.append(problem)

    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures or review:
        return 1 if failures else 2
    print(f"PASS the packaged guard kept the new chute in {OVERLAPS} replacements within one tick and after one change of "
          "dimension. Create alone. The guard stays a trial")
    return 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path)
    parser.add_argument("code", type=int)
    args = parser.parse_args(argv)
    if not args.log.is_file():
        print("INCOMPLETE The log is missing")
        return 2
    return judge(args.log.read_text(encoding="utf8", errors="replace"), args.code)


if __name__ == "__main__":
    raise SystemExit(main())
