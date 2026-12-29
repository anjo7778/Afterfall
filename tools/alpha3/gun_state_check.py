"""Does Afterfall's own state survive in Calvale with TaCZ and LesRaisins? One save, two reopens, NeoForge 21.1.262.

State, aid, dispatch, stored bandages and city loot were judged on this loader only without TaCZ, at cf911d2. Here the frozen
CityStateCheck.java runs with the chosen gun profile, and state_check.py judges it with every rule unchanged. Only the site, its
expected district and the list of mods differ.

prepare               Write the fixture, and the molotov trial of explore_limit_trial.py. Both are test code.
judge ROOT --exit N   Read-only. Requires nbtlib 2.0.4. Exit 0 pass, 1 failure, 2 incomplete. No exit is a release.
"""
import argparse
from pathlib import Path
from unittest import mock

import explore_check
import explore_limit_trial
import loot_limit_trial
from reopen_check import PASSES, SCOPES, check_log
import same_save_guns
import state_check

REPO = explore_check.REPO
FROZEN = "src/citystate/java/dev/afterfall/CityStateCheck.java"
OUT = "build/alpha3-gun-state/java/dev/afterfall"
X, Z = explore_check.CENTER
# District.java: 512 blocks, so 32 chunks.
LEDGER = state_check.LEDGER | {"Districts": [state_check.LEDGER["Districts"][0] | {"X": X // 32, "Z": Z // 32}]}
REPLACED = (
    ('List.of("zct_cities", "create", "railways", "createbigcannons", "simulated", "sable")', 'List.of("zct_cities", "tacz", "lrtactical")'),
    ('            require(!ModList.get().isLoaded("tacz"), "TaCZ is not part of this profile");\n',
     '            for (var mod : List.of("create", "simulated", "sable", "zct_lights", "pointblank")) {\n'
     '                require(!ModList.get().isLoaded(mod), mod + " is not part of this profile");\n'
     "            }\n"),
    ("AF_ZCT_SAVE start scope=full", "AF_ZCT_SAVE start scope=zct"),
    ("SEED = 7211L;", f"SEED = {explore_check.SEED}L;"),
    ("CENTER = new ChunkPos(114, 432);", f"CENTER = new ChunkPos({X}, {Z});"),
    ("SITE = new ChunkPos(114, 430);", "SITE = CENTER;"),
    (" LIMIT = 480_000_000_000L;", " LIMIT = 900_000_000_000L;"),
    ('require(enabled.contains("file/no-tacz"), "the no-tacz overlay is not enabled");',
     'require(enabled.stream().noneMatch(id -> id.startsWith("file/")), "unexpected data packs " + enabled);'),
)


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The state fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def judge(root, code):
    def zct_log(log, exit_code):
        return check_log(log, exit_code, "zct")

    # state_check.py asks for the full scope by name.
    with mock.patch.multiple(state_check, SCOPES={"full": SCOPES["zct"]}, LEDGER=LEDGER, check_log=zct_log):
        failures, review = state_check.judge(root, code)
    for number in range(1, PASSES + 1):
        world = root / "copies" / str(number)
        if (world / "level.dat").is_file():
            failures += same_save_guns.check_profile(world)
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live, state and copies")
    command.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    if args.command == "prepare":
        (REPO / OUT).mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        for change, source in ((derive, FROZEN), (explore_limit_trial.derive, loot_limit_trial.FROZEN)):
            target = REPO / OUT / Path(source).name
            target.write_text(change((REPO / source).read_text(encoding="utf8")), encoding="utf8")
            print(f"Wrote {target.relative_to(REPO).as_posix()}")
        return 0
    failures, review = judge(args.root, args.exit)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("AFTERFALL STATE WITH GUNS:", ("PASSED at Calvale, one save, two reopens", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. The molotov trial is test code and not adopted. Two reopens in one game process, peaceful, no gun fired")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
