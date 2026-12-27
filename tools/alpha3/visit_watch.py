"""Decide from a game log and process state whether a benchmark visit can still succeed.

Standalone. The queued benchmark does not use it. It never starts or stops a process: watch()
returns a verdict and the caller decides. On the command line it replays a preserved log.
"""
import argparse
from datetime import datetime
from pathlib import Path
import re
import time

ERROR = re.compile(r"/(?:ERROR|FATAL)(?:\]|/)")
# NeoForge logs these after any registration exception. Modded content is gone, so no visit can follow.
REGISTRATION = ("Failed to register some entries", "Rolling back to VANILLA state")
CRASH = "Game crashed!"
STAMP = re.compile(r"\[(\d{2}[A-Z][a-z]{2}\d{4} \d{2}:\d{2}:\d{2}\.\d{3})\]")
FAILED = ("registration", "crash", "premature", "timeout", "review")


class Visit:
    """Follow one log. Text may arrive in any pieces, only whole lines are judged."""

    def __init__(self, side="client"):
        if side not in ("client", "server"):
            raise ValueError(f"Unknown side {side}")
        self.side = side
        self.partial = ""
        self.failure = self.first_error = None
        self.joined = self.stopping = self.saved = False
        self.windows = 0

    def feed(self, text):
        *lines, self.partial = (self.partial + text).split("\n")
        for line in lines:
            self.line(line)
            if self.failure:
                break

    def line(self, line):
        if ERROR.search(line):
            self.first_error = self.first_error or line.strip()[:300]
            if any(marker in line for marker in REGISTRATION):
                self.failure = "registration", line.strip()[:300]
        if CRASH in line:
            self.failure = self.failure or ("crash", line.strip()[:300])
        if self.side == "client":
            self.joined |= "ARRIVAL start " in line
            match = re.search(r"ARRIVAL window=(\d+) ", line)
            self.windows = max(self.windows, int(match[1])) if match else self.windows
            self.stopping |= "Stopping!" in line
        else:
            self.joined |= " joined the game" in line
            self.saved |= "All dimensions are saved" in line

    def stage(self):
        if self.side == "server":
            return "after the player joined" if self.joined else "before any player joined"
        return f"during the visit, {self.windows} of 3 windows done" if self.joined else "before the visit started"

    def finished(self):
        return self.windows == 3 and self.stopping if self.side == "client" else self.joined and self.saved

    def verdict(self, exit_code=None):
        """Return None while the visit can still succeed, otherwise a result and a reason."""
        if exit_code is not None and self.partial:
            self.feed("\n")  # The process is gone, so the last line will not grow.
        first = f". First error: {self.first_error}" if self.first_error else ""
        if self.failure:
            kind, line = self.failure
            return kind, f"{self.side} {self.stage()}: {line}{first}"
        if exit_code is None:
            return None
        if not self.finished():
            return "premature", f"{self.side} exited with {exit_code} {self.stage()}{first}"
        if exit_code != 0:
            return "review", f"{self.side} finished its visit but exited with {exit_code}{first}"
        return "finished", f"{self.side} ended normally. Use the full report for errors and measurements"


class Tail:
    """Read what was added to a log that may not exist yet or may be replaced by a shorter one."""

    def __init__(self, path):
        self.path, self.offset, self.rest = path, 0, b""

    def read(self):
        try:
            with self.path.open("rb") as log:
                if log.seek(0, 2) < self.offset:
                    self.offset, self.rest = 0, b""
                log.seek(self.offset)
                data = log.read()
        except FileNotFoundError:
            return ""
        self.offset += len(data)
        data = self.rest + data
        cut = data.rfind(b"\n") + 1  # Keep a split character with its line.
        self.rest = data[cut:]
        return data[:cut].decode("utf8", errors="replace").replace("\r\n", "\n")

    def last(self):
        data, self.rest = self.rest, b""
        return data.decode("utf8", errors="replace")


def watch(poll, path, limit, side="client", interval=1.0, clock=time.monotonic, sleep=time.sleep):
    """Wait for a verdict. poll() returns the exit code or None, such as subprocess.Popen.poll."""
    visit, tail, began = Visit(side), Tail(path), clock()
    while True:
        code = poll()  # Before reading, so lines written just before the exit are not missed.
        visit.feed(tail.read())
        if code is not None:
            visit.feed(tail.last())
        result = visit.verdict(code)
        if result:
            return result
        if clock() - began >= limit:
            return "timeout", f"{side} still running after {limit} seconds, {visit.stage()}"
        sleep(interval)


def seconds_between(first, last):
    stamps = [STAMP.search(line or "") for line in (first, last)]
    if not all(stamps):
        return None
    begin, end = (datetime.strptime(stamp[1], "%d%b%Y %H:%M:%S.%f") for stamp in stamps)
    return (end - begin).total_seconds()


def replay(text, exit_code, side="client"):
    """Return the verdict for a stopped log, the line that decided it, and the lines read after it."""
    visit, lines = Visit(side), text.splitlines()
    for i, line in enumerate(lines):
        visit.feed(line + "\n")
        if visit.failure:
            return visit.verdict(), line, lines[i + 1:]
    return visit.verdict(exit_code), None, []


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("log", type=Path, help="Preserved latest.log. It is only read")
    parser.add_argument("--exit", type=int, required=True, help="Recorded exit code of that process")
    parser.add_argument("--side", choices=("client", "server"), default="client")
    args = parser.parse_args(argv)
    text = args.log.read_text(encoding="utf8", errors="replace")
    (result, reason), line, later = replay(text, args.exit, args.side)
    print(f"{result}: {reason}")
    if line:
        stamped = [entry for entry in text.splitlines() if STAMP.search(entry)]
        if stamped and STAMP.search(line):
            print(f"Known {seconds_between(stamped[0], line):.1f} s after the first log line, "
                  f"{seconds_between(line, stamped[-1]):.1f} s before the last. {len(later)} lines followed")
    return int(result in FAILED)


if __name__ == "__main__":
    raise SystemExit(main())
