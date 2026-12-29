"""Trial inside the exploration check: does the stack limit of a fresh LesRaisins molotov explain the changed barrel?

In run 52483602993 one molotov in the barrel at (3260, 96, -1924) gained minecraft:max_stack_size 3 on its first reload. The trial
of loot_limit_trial.py passed for two other kinds. Here the same code, unchanged but for the kind, handles only molotovs whose loot
the click rolls. It writes and reads the stack in memory and keeps the result only if exactly the limit that was already in effect
was added. So a conversion proves the cause, and the later visits show whether limit, count and contents then stay. Test code only.

prepare                  Write the fixtures.
judge ROOT --exits A B C Two verdicts. First the strict one of explore_change_check.py, unchanged, then the trial. Read-only.

Exit 1 if either failed, else 2 if either is incomplete, else the strict exit 0 or 3. No exit is a release or an adoption.
"""
from pathlib import Path
import sys
from unittest import mock

import blood_pack_check
import explore_change_check
import explore_check
import loot_limit_trial
import stack_limit_report

REPO = explore_check.REPO
DERIVED = Path(explore_check.DERIVED).with_name("BloodPackReload.java").as_posix()
KIND, LIMIT = "lrtactical:molotov", 3
KINDS = (("lrtactical:throwable", "ThrowableId", KIND, LIMIT),)
REPLACED = (
    ("for the two kinds below", "for the one kind below"),
    ('"lrtactical:consumable", List.of("ConsumableId", "lrtactical:blood_pack"),\n            ', ""),
    ('List.of("ThrowableId", "lrtactical:rgn")', f'List.of("ThrowableId", "{KIND}")'),
)


def derive(source):
    source = loot_limit_trial.derive(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The trial fix no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def check_limits(logs):
    """logs holds the text of each process. The watcher is independent of the trial and sees each stack after it."""
    failures, review = [], []
    seen = [stack_limit_report.read(log) for log in logs]
    done = {(row["pos"], int(row["slot"])): row for row in map(lambda match: match.groupdict(), blood_pack_check.ROW.finditer(logs[0]))
            if row["result"] == "converted"}
    for number, stacks in enumerate(seen, 1):
        for place, rows in sorted(stacks.items()):
            for row in (row for row in rows if row["when"] == "opened"):
                print(f"Process {number}, {row['item']} at {place}: count {row['count']}, limit in effect {row['effective']}, stored "
                      f"{row['own']}, item type {row['default']}, after a reload in memory {row['reloaded']}, still the same item {row['same']}")
                if row["same"] == "false":
                    failures.append(f"Process {number}: {row['item']} at {place} still changes when it is reloaded: {row['data'][:300]}")
    for place, row in sorted(done.items()):
        for number, stacks in enumerate(seen, 1):
            now = next((found for found in stacks.get(place, []) if found["when"] == "opened"), None)
            if now is None:
                review.append(f"Process {number}: the converted stack at {place} was not seen in its container")
            elif (KIND not in now["data"] or now["count"] != row["count"]
                    or {now["effective"], now["own"], now["reloaded"]} != {str(LIMIT)}):
                failures.append(f"Process {number}: the converted stack at {place} is no longer {row['count']}x {KIND} with limit {LIMIT}")
    return failures, review


def judge_trial(root):
    paths = [root / f"logs/part{number}.log" for number in (1, 2, 3)]
    try:
        with mock.patch.object(loot_limit_trial, "KINDS", KINDS):
            results = [loot_limit_trial.check_trial(root)]
        results.append(check_limits([path.read_text(encoding="utf8", errors="replace") if path.is_file() else "" for path in paths]))
    except (KeyError, OSError, TypeError, ValueError) as problem:
        results = [([f"The trial could not be judged: {problem!r}"], [])]
    return [[problem for result in results for problem in result[kind]] for kind in (0, 1)]


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    strict = explore_change_check.main(argv)
    if argv[0] == "prepare":
        (REPO / DERIVED).write_text(derive((REPO / loot_limit_trial.FROZEN).read_text(encoding="utf8")), encoding="utf8")
        print(f"Wrote {DERIVED}")
        return strict
    print("=== TRIAL")
    failures, review = judge_trial(Path(argv[1]))
    for word, problems in (("TRIAL FAIL", failures), ("TRIAL INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    print(f"STRICT VERDICT, rules unchanged: exit {strict}, " + {
        0: "passed with the trial active", 1: "FAILED", 2: "INCOMPLETE", 3: "INCOMPLETE, only explained entities are gone"}[strict])
    print("TRIAL VERDICT:", "FAILED" if failures else "INCOMPLETE" if review else
          "PASSED, the added limit was already in effect, and limit and count stayed over both restarts")
    print("RELEASE: BLOCKED. Test code, not adopted. Without it the exploration check stays failed, run 52483602993")
    return 1 if failures or strict == 1 else 2 if review or strict == 2 else strict


if __name__ == "__main__":
    raise SystemExit(main())
