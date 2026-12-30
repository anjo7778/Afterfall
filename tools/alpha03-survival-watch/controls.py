"""GitHub-hosted parser controls. No client, world, subprocess or gameplay claim."""
from contextlib import redirect_stdout
import io
import json
import os
from pathlib import Path
import runpy
import sys
import tempfile
from unittest.mock import patch


STAMP = "[01Jan2026 12:00:00.000] "
SERVER = STAMP + "[Server thread/INFO] [dev.afreach.OpenDay/]: AF_OPEN "
RENDER = STAMP + "[Render thread/INFO] [dev.afreach.OpenDay/]: AF_OPEN "
SAVE = STAMP + ("[Server thread/INFO] [net.minecraft.server.MinecraftServer/]: "
                "ThreadedAnvilChunkStorage: All dimensions are saved")
MISSING = "Missing ordered observation, save or shutdown"
UNPROVEN = "AF_ACQUISITION_UNPROVEN"
INTERRUPTED = "AF_ACQUISITION_INTERRUPTED"
DISTRICT = "No qualifying protected ZCT district birth"
PASSES = ["AF_DISTRICT_PASS", "AF_ACQUISITION_PASS"]


def check(condition):
    if not condition:
        raise ValueError("invalid synthetic result")


def frame(rows):
    return "\n".join(row if row == SAVE else (RENDER if row == "CLOSED" else SERVER) + row for row in rows)


def read(log, reason):
    stream = io.StringIO()
    with redirect_stdout(stream):
        try:
            assess(log)
        except SystemExit as error:
            check(reason is not None and error.code == reason)
            print(error.code)
        else:
            check(reason is None)
    return stream.getvalue()


def screened(raw, process_status, exit_cause, expected):
    # Only SystemExit is expected. Any Python error aborts the suite.
    output = io.StringIO()
    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as folder:
        candidate = Path(folder) / "synthetic.txt"
        candidate.write_text(raw, encoding="utf-8")
        with redirect_stdout(output), patch.object(sys, "argv", ["screen.py", str(candidate), str(process_status)]):
            try:
                screen()
            except SystemExit as error:
                check(exit_cause is not None and error.code == exit_cause)
            else:
                check(exit_cause is None)
    rows = output.getvalue().splitlines()
    check(rows == expected)
    if exit_cause is not None:
        check(all(marker not in output.getvalue() for marker in PASSES))
    return rows


def counts(line):
    check(line.startswith("AF_ACQUISITION "))
    return json.loads(line.split(" ", 1)[1])


def rejected(log, reason):
    raw = read(log, reason)
    check(raw == reason + "\n")
    expected = ["AF_ACQUISITION_FAILURE shutdown"] if reason in (MISSING, "Invalid save record") else []
    screened(raw, 1, 1, expected)


def unproven(rows, why, opportunities=0):
    raw = read(frame(rows), UNPROVEN)
    lines = raw.splitlines()
    check(len(lines) == 5 and lines[-2:] == ["AF_DISTRICT_PASS", UNPROVEN])
    result = screened(raw, 1, UNPROVEN, lines[:3])
    a = counts(result[0])
    check(a["status"] == "COMPLETE" and a["live"] == a["shared"] == 1 and a["reasons"][why] == 1)
    check(a["closing"] == int(why == "CLOSED") and a["closing_visible_in_range"] == 0)
    check(a["opportunities_without_lock"] == opportunities)
    return raw


def interrupted(rows, status, admitted):
    raw = read(frame(rows), INTERRUPTED)
    lines = raw.splitlines()
    check(len(lines) == 2 and lines[-1] == INTERRUPTED and all(marker not in raw for marker in PASSES))
    result = screened(raw, 1, 1, lines[:1])
    a = counts(result[0])
    check(a["status"] == status and a["offers"] == a["live"] == a["shared"] == admitted)
    check(a["fire"] == a["sensitive"] == 0 and a["saved"] == a["clean_exit"] == 1)
    check(a["locked"] == a["closing"] == a["reasons"]["CLOSED"] == a["closing_visible_in_range"] == admitted)
    check(a["observed"] == a["visible"] == 4 * admitted and a["ranged"] == a["opportunity"] == 3 * admitted)
    check(a["same_body_sun"] == 0)


def change(row, updates):
    words = row.split()
    for index, value in updates.items():
        words[index] = str(value)
    return " ".join(words)


if __name__ == "__main__":
    check(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
          and os.environ.get("GITHUB_REPOSITORY") == "anjo7778/Afterfall"
          and os.environ.get("GITHUB_REF") == "refs/heads/codex/ci-alpha03-combined"
          and os.environ.get("GITHUB_RUN_ATTEMPT") == "1" and os.environ.get("GITHUB_EVENT_NAME") == "push")
    assess = runpy.run_path(sys.argv[1])["assess"]
    screen = runpy.run_path(str(Path(__file__).with_name("screen.py")))["main"]
    slots = ["READY 1", "SLOT 0 200 0 0 1 1 LIVE 0 TAKEN"]
    slots += [f"SLOT {i} {200 + 100*i} 1 1 1 1 NO_FINALIST 0 TAKEN" for i in range(1, 12)]
    tracks = ["BIRTH 0 1 1 GRASS DRY 0 210 0 0 OTHER_Y", "LIGHT 0 1110 1 1 210 0 0 0 0 0 900",
              "EDGE OTHER_Y 1 0"]
    closed = "TRACK 0 CLOSED 4 4 3 3 0 10 1 1 3 3 3 25 25 24 500 1"
    tail = ["END 1111 1", SAVE, "CLOSED"]
    head = slots + tracks
    good = frame(head + [closed] + tail)
    success = read(good, None)
    accepted = success.splitlines()
    check(len(accepted) == 5 and accepted[-2:] == PASSES)
    positive = counts(screened(success, 0, None, accepted)[0])
    check(positive["same_body_sun"] == positive["closing_visible_in_range"] == positive["locked_both"] == 1)
    checked = 1

    for edits, reason in (
            ({1: 1}, "Missing or invalid pursuit"),
            ({3: 3, 4: 3}, "Missing approach samples"),
            ({8: 0}, "Movement claim without lock"),
            ({14: 101}, "Invalid pursuit distance"),
            ({15: 19, 16: 19}, "Unproven pursuit"),
            ({16: 9}, "Unproven pursuit"),
            ({17: 499}, "Unproven pursuit"),
            ({18: 0}, "Unproven pursuit")):
        rejected(frame(head + [change(closed, edits)] + tail), reason)
        checked += 1

    for why in ("CONTACT", "LOST", "EXTERNAL", "DAMAGE", "GAP", "OTHER_TARGET", "NOISE", "UNSUPPORTED"):
        row = "TRACK 0 " + why + " 3 3 2 2 0 10 1 1 3 3 3 15 15 12 275 1"
        unproven(head + [row] + tail, why)
        checked += 1
    unlocked = "TRACK 0 UNLOCKED 112 53 22 5 2 0 0 0 0 0 0 0 0 0 0 0"
    unproven(head + [unlocked] + tail, "UNLOCKED", 1)
    checked += 1

    for body, reason in (
            (head + [closed, closed] + tail, "Cohort mismatch"),
            (head + tail, "Missing or invalid pursuit"),
            (head + [closed, tail[0], tail[2]], MISSING),
            (head + [closed] + tail[:-1], MISSING)):
        rejected(frame(body), reason)
        checked += 1

    fire = read(frame(slots + [tracks[0], tracks[1].replace("210 0 0", "210 1 0"), tracks[2], closed] + tail),
                DISTRICT)
    failure = fire.splitlines()
    check(len(failure) == 4 and failure[3] == DISTRICT and counts(failure[0])["fire"] == 1)
    screened(fire, 1, 1, failure[:3] + ["AF_ACQUISITION_FAILURE district"])
    checked += 1
    short = slots[:2] + [tracks[0].replace("210", "40"), "LIGHT 0 40 1 1 40 0 0 0 0 0 0",
                         tracks[2], closed, "HALT HURT 41 1"] + tail[1:]
    interrupted(short, "HURT", 1)
    checked += 1
    interrupted(["READY 1", "HALT MOVED 0 0"] + tail[1:], "MOVED", 0)
    checked += 1
    check(checked == 25)

    # Additional independent adversarial controls. A legitimate hidden lock may show movement only.
    guards = 0
    for edits in ({9: 2}, {4: 3, 9: 2}, {4: 3, 10: 2}, {4: 3, 7: 1, 9: 3}):
        rejected(frame(head + [change(closed, edits)] + tail), "Lock sample missing")
        guards += 1
    for edits in ({4: 3, 6: 2, 9: 2}, {4: 3, 6: 2, 10: 2}, {4: 3, 6: 2, 7: 1, 9: 3}):
        unseen = unproven(head + [change(closed, edits)] + tail, "CLOSED")
        guards += 1
        screened(unseen.replace(UNPROVEN, "AF_ACQUISITION_PASS"), 0, "AF_ACQUISITION_HOLD sight", [])
        guards += 1
    for bad in ("Missing marker All dimensions are saved", SAVE.replace("INFO", "WARN"),
                SAVE.replace("MinecraftServer", "OtherServer"), SAVE + " extra"):
        rejected(good.replace(SAVE, bad), "Invalid save record")
        guards += 1
    for bad in (good.replace(SERVER, "AF_OPEN "), good.replace(RENDER, SERVER)):
        rejected(bad, "Invalid observer record")
        guards += 1
    screened(success, 1, "AF_ACQUISITION_HOLD exit", [])
    guards += 1
    check(guards == 17 and checked == 25)
    print(f"AF_ACQUISITION_GUARDS cases={guards} launches=0")
    print(f"AF_ACQUISITION_CONTROLS cases={checked} launches=0")
