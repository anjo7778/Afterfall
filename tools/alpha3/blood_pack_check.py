"""Judge the opt-in blood pack trial from the lines of BloodPackReload and of the independent StackLimitWatch.

Pass: every fresh blood pack was converted once, at its first opening, with the same count and no other slot changed. It
then counts as the same item as its reloaded form, and its data stays identical in all three visits.
The strict gun check is separate and unchanged. This judge never replaces its result.
Exit 0 pass, 1 failure, 2 incomplete evidence. Needs no other package.
"""
import argparse
from pathlib import Path
import re

import stack_limit_report

ROW = re.compile(r"AF_BLOOD_PACK pass=(?P<visit>\d+) pos=(?P<pos>\S+) slot=(?P<slot>\d+) count=(?P<count>\d+) "
                 r"now=(?P<now>\d+) limit=(?P<limit>\d+) before=(?P<before>true|false) after=(?P<after>true|false) "
                 r"others=(?P<others>true|false) result=(?P<result>\w+)")
VISITS = {"1", "2", "3"}


def judge(log):
    failures, review = [], []
    seen = {key: [row for row in rows if stack_limit_report.BLOOD_PACK in row["data"]]
            for key, rows in stack_limit_report.read(log).items()}
    converted = {}
    for match in ROW.finditer(log):
        row = match.groupdict()
        name = f"Blood pack at {row['pos']}, slot {row['slot']}, visit {row['visit']}"
        print(f"{name}: {row['result']}, count {row['count']} to {row['now']}, limit {row['limit']}")
        if row["result"] != "converted":
            failures.append(f"{name}: left unchanged, {row['result']}")
            continue
        if row["visit"] != "1":
            failures.append(f"{name}: converted after a reopen, so the first conversion was not saved")
        if row["count"] != row["now"] or row["after"] != "true" or row["others"] != "true":
            failures.append(f"{name}: the count, the result or another slot is wrong")
        if row["before"] != "false":
            review.append(f"{name}: it matched its reloaded form before, so the trial had nothing to solve")
        if row["pos"] == "unknown":
            review.append(f"{name}: no single position, so it cannot be followed")
        else:
            converted[row["pos"], int(row["slot"])] = row

    for (pos, slot), rows in sorted(seen.items()):
        name = f"Blood pack at {pos}, slot {slot}"
        for row in rows:
            if row["same"] != "true" or row["own"] != row["effective"]:
                failures.append(f"{name}, visit {row['visit']} {row['when']}: still differs from its reloaded form")
        if rows and len({row["data"] for row in rows}) != 1:
            failures.append(f"{name}: its stored data changed between the visits")
    for (pos, slot), row in sorted(converted.items()):
        rows = seen.get((pos, slot), [])
        if any(other["count"] != row["count"] or other["effective"] != row["limit"] for other in rows):
            failures.append(f"Blood pack at {pos}, slot {slot}: count or limit changed after the conversion")
        if missing := VISITS - {other["visit"] for other in rows if other["when"] == "opened"}:
            review.append(f"Blood pack at {pos}, slot {slot}: not seen when opened in visits {sorted(missing)}")
    if not converted:
        review.append("No fresh blood pack was converted and followed")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Client log of the trial run")
    path = parser.parse_args(argv).log
    failures, review = judge(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS fresh blood packs match their reloaded form and stayed exact in all three visits")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
