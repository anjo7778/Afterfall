"""Why did entities outside the site vanish between two copies of one save? A diagnosis with evidence for each single one.

The visits and the strict rules are those of same_save_guns.py, unchanged. EntityLifeWatch.java runs beside them and only reads.
An entity counts as explained only if its own UUID has one recorded end, and that end fits both saves:
- an item merged into another one, which is then followed in the same way
- an item reached its lifetime, and its age fits the game time that passed
- a falling block landed, and the later copy holds that block at that place
- a falling block broke into an item at the same tick and place, which is then followed in the same way
Everything else stays unexplained, whatever its type. There is no list of harmless types.

prepare                  Write the fixture of the same-save check with gun mods.
judge ROOT --exits A B C Print the strict result, then each entity. Read-only. Requires nbtlib 2.0.4.

Exit 1 the strict rules failed, 2 something is missing or unexplained, or no entity vanished, so nothing was learned.
Exit 3 the strict check is incomplete only because of entities that are all explained. 3 is not a pass. There is no exit 0.
"""
import argparse
from collections import Counter
import math
from pathlib import Path
import re
from uuid import UUID

import compare
import growth_check
import growth_control
import same_save_check
import same_save_guns
import save_check

REPO = same_save_check.REPO
DERIVED = "build/alpha3-entity-life/java/dev/afterfall/GrowthCheck.java"
LINE = re.compile(r"AF_ZCT_LIFE (load|join|end|closed) (.+)")
STRICT = re.compile(r"Step \d: Entities gone from chunks outside the site: ")
ITEM, FALLING = "minecraft:item", "minecraft:falling_block"


def name(uuid):
    """The four signed numbers of a saved UUID as the text that the game logs."""
    return str(UUID("".join(f"{part & 0xFFFFFFFF:08x}" for part in uuid)))


def state(text):
    """One form for a block state of the log and of a save. The order of its properties has no meaning."""
    block, _, props = text.replace("Block{", "").replace("}", "").rstrip("]").partition("[")
    return block, tuple(sorted(props.split(","))) if props else ()


def read_life(log, part):
    """Return the records of one process and what is wrong with them as a whole."""
    rows, closed = [], []
    for kind, text in LINE.findall(log):
        row = {"kind": kind, **dict(field.split("=", 1) for field in text.split())}
        (closed if kind == "closed" else rows).append(row)
    if len(closed) != 1 or closed[0] != {"kind": "closed", "part": str(part), "lines": str(len(rows)), "full": "false"}:
        return rows, [f"The entity record of process {part} is not complete: {closed}, {len(rows)} lines"]
    return rows, []


class Step:
    """Two neighbouring copies and the record of the process between them."""

    def __init__(self, before, after, rows):
        import nbtlib

        self.left, self.right = ({name(uuid): found for uuid, found in same_save_check.read_entities(world)[0].items()}
                                 for world in (before, after))
        self.before, self.after = map(save_check.full_chunks, (before, after))
        data = nbtlib.load(before / "level.dat")["Data"]
        self.time = int(data.get("Time", -1))
        self.drops = str(data.get("GameRules", {}).get("doEntityDrops")) == "true"
        self.joins, self.ends, self.used = {}, {}, set()
        # Replay every stack size, so that a merge must add up in the record and in the saves.
        self.counts, self.wrong = {uuid: int(entity["Item"]["count"]) for uuid, (_, entity) in self.left.items()
                                   if str(entity["id"]) == ITEM and "Item" in entity}, set()
        for row in rows:
            uuid = row["uuid"]
            if row["kind"] == "join":
                self.joins[uuid] = row
                if "count" in row:
                    self.counts[uuid] = int(row["count"])
            elif row["kind"] == "end":
                self.ends.setdefault(uuid, []).append(row)
                if row.get("into", "-") != "-":
                    into, total = row["into"], int(row["total"])
                    if self.counts.get(into, -1) + int(row["count"]) != total:
                        self.wrong |= {uuid, into}
                    self.counts[into] = total

    def item(self, uuid):
        """Item, age, lifetime and game time when this process first saw the entity."""
        if uuid in self.left:
            entity = self.left[uuid][1]
            return str(entity["Item"]["id"]), int(entity["Age"]), int(entity["Lifespan"]), self.time
        if uuid in self.joins:
            row = self.joins[uuid]
            return row["item"], int(row["age"]), int(row["lifespan"]), int(row["time"])
        return None

    def follow(self, uuid, trail=()):
        """Return whether the evidence for this entity is complete, and the story."""
        if uuid in trail:
            return False, "the record runs in a circle"
        if uuid in self.right:
            return self.saved(uuid)
        ends = self.ends.get(uuid, [])
        if len(ends) != 1:
            return False, f"{len(ends)} recorded ends"
        end = ends[0]
        if end["reason"] != "DISCARDED":
            return False, f"ended by {end['reason']} from {end['from']}"
        if end["type"] == ITEM:
            return self.item_end(uuid, end, (*trail, uuid))
        if end["type"] == FALLING and uuid in self.left:
            return self.falling_end(uuid, end, (*trail, uuid))
        return False, f"no rule for its end from {end['from']}"

    def saved(self, uuid):
        entity, start = self.right[uuid][1], self.item(uuid)
        if str(entity["id"]) != ITEM or start is None:
            return False, "the later copy holds another entity"
        found = str(entity["Item"]["id"]), int(entity["Item"]["count"])
        if uuid in self.wrong or found != (start[0], self.counts.get(uuid)):
            return False, f"the later copy holds {found}, the record {start[0], self.counts.get(uuid)}"
        return True, f"{found[1]}x {found[0]} is in the later copy"

    def item_end(self, uuid, end, trail):
        start = self.item(uuid)
        if start is None or uuid in self.wrong or (end["item"], int(end["count"])) != (start[0], self.counts.get(uuid)):
            return False, f"its content does not fit the save: {end['count']}x {end['item']}"
        what, first = f"{end['count']}x {end['item']}", end["from"].split(">")[0]
        if first == "ItemEntity.merge" and end["left"] == "0" and end["into"] != "-":
            fine, story = self.follow(end["into"], trail)
            return fine, f"{what} merged into {end['into']}, then {story}"
        age, lifespan, passed = int(end["age"]), int(end["lifespan"]), int(end["time"]) - start[3]
        if first == "ItemEntity.tick" and end["left"] == end["count"] and age >= lifespan == start[2]:
            if start[3] < 0 or not 0 <= age - start[1] <= passed + 1:
                return False, f"{what} aged from {start[1]} to {age} in {passed} ticks"
            return True, f"{what} reached its lifetime of {lifespan} ticks, age {start[1]} in the save or at its drop"
        return False, f"{what} ended from {end['from']} at age {age} of {lifespan}"

    def falling_end(self, uuid, end, trail):
        entity = self.left[uuid][1]
        was, now = state(compare.block_name(entity["BlockState"], True)), state(end["state"])
        if was[0] != now[0] or end["from"].split(">")[0] != "FallingBlockEntity.tick":
            return False, f"{was[0]} ended as {now[0]} from {end['from']}"
        items = [other for other, row in self.joins.items() if other not in self.used and row.get("item") == end["drop"]
                 and all(row[key] == end[key] for key in ("time", "x", "y", "z"))]
        if items:
            self.used.add(items[0])
            fine, story = self.follow(items[0], trail)
            return fine, f"{was[0]} broke into item {items[0]}, then {story}"
        # If it had not landed, the game would have dropped its item. That holds only under these conditions.
        if not self.drops or not int(entity.get("DropItem", 0)) or int(entity.get("CancelDrop", 1)) or end["drop"] == "minecraft:air":
            return False, f"{was[0]} ended, but landing cannot be told from vanishing"
        x, y, z = map(int, end["block"].split(","))
        held = self.block(x, y, z)
        if state(end["here"]) != now or held is None or state(held) != now:
            return False, f"{was[0]} ended at {x, y, z}, where the game had {end['here']} and the later copy has {held}"
        return True, f"{was[0]} landed at {x, y, z} and is in the later copy"

    def block(self, x, y, z):
        raw = self.after.get((x // 16, z // 16))
        section = save_check.decode(save_check.parse(raw)).get(y // 16) if raw else None
        return section(y % 16 * 256 + z % 16 * 16 + x % 16) if section else None


def explain(step, wanted):
    """The same choice of entities as in same_save_check.compare_pair."""
    gone = {uuid: found for uuid, found in step.left.items()
            if found[0] not in wanted and found[0] in step.before and uuid not in step.right}
    review = []
    for uuid, (chunk, entity) in sorted(gone.items(), key=lambda row: (row[1][0], row[0])):
        try:
            fine, story = step.follow(uuid)
        except (KeyError, ValueError) as problem:
            fine, story = False, f"its data cannot be read: {problem!r}"
        place = tuple(math.floor(float(value)) for value in entity["Pos"])
        print("EXPLAINED" if fine else "UNEXPLAINED", entity["id"], uuid, "at", place, "chunk", chunk, "-", story)
        if not fine:
            review.append(f"{entity['id']} {uuid} at {place}: {story}")
    return Counter(str(entity["id"]) for _, entity in gone.values()), review


def judge(root, codes):
    """Return the strict failures, and everything that is open."""
    failures, strict = same_save_guns.judge(root, codes)
    print("STRICT RESULT, unchanged:", "FAILED" if failures else "INCOMPLETE" if strict else "PASSED")
    for word, problems in (("FAIL", failures), ("INCOMPLETE", strict)):
        for problem in problems:
            print(" ", word, problem)
    worlds = root / "copies/1", root / "copies/2", root / "saves" / same_save_check.WORLD
    lines, review = [line for line in strict if STRICT.match(line)], [line for line in strict if not STRICT.match(line)]
    if not all((world / "level.dat").is_file() for world in worlds):
        return failures, review
    total = Counter()
    for number, wanted in ((1, growth_check.OLD), (2, growth_check.SITE)):
        path = root / f"logs/part{number + 1}.log"
        rows, problems = read_life(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "", number + 1)
        review += problems
        print(f"--- Entities gone outside the site, copy {number} to copy {number + 1}, {len(rows)} records")
        try:
            kinds, problems = explain(Step(*worlds[number - 1:number + 1], rows), wanted)
        except (KeyError, OSError, ValueError) as problem:
            kinds, problems = Counter(), [f"Step {number}: the record cannot be used: {problem!r}"]
        review += problems
        total += kinds
        # Both must speak about the same entities. The strict line lists the kinds in any order.
        counted = " ".join(line for line in lines if line.startswith(f"Step {number}: "))
        if dict(re.findall(r"'([^']+)': (\d+)", counted)) != {kind: str(count) for kind, count in kinds.items()}:
            review.append(f"Step {number}: the strict check counted other entities than {dict(kinds)}")
    print("Entities gone outside the site", dict(total))
    if not total:
        review.append("No entity vanished outside the site, so this run explains nothing")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = same_save_guns.derive((REPO / growth_control.FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review = judge(args.root, args.exits)
    for problem in review:
        print("OPEN", problem)
    code = 1 if failures else 2 if review else 3
    print("ENTITY DIAGNOSIS:", {1: "the strict check FAILED, see above", 2: "something is missing or unexplained",
                                3: "every vanished entity is explained. The strict check stays INCOMPLETE, this is NOT A PASS"}[code])
    return code


if __name__ == "__main__":
    raise SystemExit(main())
