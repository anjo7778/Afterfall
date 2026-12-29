"""Offline checks for entity_life.py on the small synthetic saves of the same-save tests. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import StringIO
from pathlib import Path
import unittest

import entity_life
import save_check
import same_save_guns
import growth_control
import test_same_save_check as same
import test_same_save_guns as guns

REPO = Path(__file__).resolve().parents[2]
PLACES = "copies/1", "copies/2", same.FINAL
OUTSIDE = 206, -122  # A complete chunk next to the site.
X, Z = 16 * OUTSIDE[0] + 3, 16 * OUTSIDE[1] + 3
FALL, SMALL, BIG, OLD, DROP = 21, 22, 23, 24, 25
GRAVEL = "Block{minecraft:gravel}"


def uuid(number):
    return entity_life.name((0, 0, 0, number))


def line(kind, number, falling=False, **fields):
    base = {"part": 2, "time": 1100, "uuid": uuid(number), "type": f"minecraft:{'falling_block' if falling else 'item'}",
            "x": X + .5, "y": 64.0, "z": Z + .5}
    return f"AF_ZCT_LIFE {kind} " + " ".join(f"{key}={value}" for key, value in {**base, **fields}.items())


def fell(**fields):
    return line("end", FALL, True, **{"from": "FallingBlockEntity.tick", "reason": "DISCARDED", "state": GRAVEL, "here": GRAVEL,
                                      "block": f"{X},64,{Z}", "drop": "minecraft:gravel", **fields})


def ended(number, count, **fields):
    return line("end", number, **{"from": "ItemEntity.tick", "reason": "DISCARDED", "item": "minecraft:flint", "count": count,
                                  "left": count, "age": 6000, "lifespan": 6000, "into": "-", "total": 0, **fields})


def merged(**fields):
    return ended(SMALL, 2, **{"from": "ItemEntity.merge>ItemEntity.tryToMerge", "left": 0, "age": 50, "into": uuid(BIG),
                              "total": 5, **fields})


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class EntityLifeTest(unittest.TestCase):
    """The first copy holds a falling gravel block and three item stacks outside the site. Later only one stack is left."""

    def build(self, records, *, count=5, block="minecraft:gravel", closed=True, extra=(), first=None):
        import nbtlib
        from nbtlib import Byte, Compound, Double, File, Int, IntArray, List, Long, Short, String

        def entity(kind, number, **values):
            return Compound({"id": String(kind), "UUID": IntArray([0, 0, 0, number]),
                             "Pos": List[Double](map(Double, (X + .5, 70, Z + .5))), **values})

        def item(number, count, age=10):
            return entity("minecraft:item", number, Age=Short(age), Lifespan=Int(6000), Item=Compound(
                {"id": String("minecraft:flint"), "count": Int(count)}))

        builder = guns.SameSaveGunsTest()
        self.addCleanup(builder.doCleanups)
        builder.build()
        self.root = builder.root
        falling = entity("minecraft:falling_block", FALL, DropItem=Byte(1), CancelDrop=Byte(0),
                         BlockState=Compound({"Name": String("minecraft:gravel")}))
        before = [falling, item(SMALL, 2), item(BIG, 3), item(OLD, 1, 5950)] if first is None else first(entity)
        after = [item(BIG, count)] + [item(number, 1) for number in extra] if first is None else []
        for place in PLACES:
            path = self.root / place
            self.add(path / "region/r.6.-4.mca", File({
                "Status": String("minecraft:full"), "xPos": Int(OUTSIDE[0]), "zPos": Int(OUTSIDE[1]),
                "block_entities": List[Compound]([]), "sections": List[Compound]([Compound({
                    "Y": Int(4), "block_states": Compound({"palette": List[Compound]([Compound({"Name": String(
                        "minecraft:air" if place == PLACES[0] else block)})])})})])}))
            self.add(path / "entities/r.6.-4.mca", File({"Entities": List[Compound](before if place == PLACES[0] else after)}))
            level = nbtlib.load(path / "level.dat")
            level["Data"].update(Time=Long(1000), GameRules=Compound({"doEntityDrops": String("true")}))
            level.save(path / "level.dat", gzipped=True)
        for part, rows in ((2, records), (3, ())):
            with (self.root / f"logs/part{part}.log").open("a", encoding="utf8") as log:
                log.write("\n" + "\n".join(rows))
                if closed:
                    log.write(f"\nAF_ZCT_LIFE closed part={part} lines={len(rows)} full=false")

    @staticmethod
    def add(path, chunk):
        chunks = {key: save_check.parse(raw) for key, raw in save_check.records(path.parent)}
        same.SameSaveTest.write(path, {**chunks, OUTSIDE: chunk})

    def assert_result(self, expected, *texts):
        with redirect_stdout(StringIO()) as out:
            found = entity_life.main(["judge", str(self.root), "--exits", "0", "0", "0"])
        self.assertEqual(expected, found, out.getvalue())
        for text in texts:
            self.assertIn(text, out.getvalue())

    def test_every_end_with_evidence_is_explained_but_no_pass(self):
        self.build([fell(), merged(), ended(OLD, 1)])
        self.assert_result(3, "STRICT RESULT, unchanged: INCOMPLETE", "NOT A PASS", "minecraft:gravel landed at",
                           "5x minecraft:flint is in the later copy", "reached its lifetime of 6000")

    def test_broken_block_is_followed_to_its_item(self):
        rows = [fell(here="Block{minecraft:torch}", drop="minecraft:flint"),
                line("join", DROP, item="minecraft:flint", count=1, age=0, lifespan=6000, **{"from": "FallingBlockEntity.tick"}),
                merged(), ended(OLD, 1)]
        self.build(rows, extra=(DROP,), block="minecraft:stone")
        self.assert_result(3, f"broke into item {uuid(DROP)}, then 1x minecraft:flint is in the later copy")
        self.build(rows, block="minecraft:stone")  # The item is in neither the record nor the save.
        self.assert_result(2, "broke into item", "0 recorded ends")

    def test_one_missing_or_wrong_proof_stays_open(self):
        good = {"fall": fell(), "merge": merged(), "old": ended(OLD, 1)}
        for change, options, text in (
                ({"fall": None}, {}, "OPEN minecraft:falling_block"),
                ({"old": None}, {}, "0 recorded ends"),
                ({"fall": fell(here="Block{minecraft:stone}")}, {}, "where the game had"),
                ({}, {"block": "minecraft:stone"}, "the later copy has minecraft:stone"),
                ({"fall": fell(**{"from": "Commands.kill"})}, {}, "from Commands.kill"),
                ({"fall": fell(reason="KILLED")}, {}, "ended by KILLED"),
                ({}, {"count": 4}, "the later copy holds ('minecraft:flint', 4)"),
                ({"merge": merged(total=6)}, {}, "does not fit the save"),
                ({"merge": merged(into="-", total=0)}, {}, "ended from ItemEntity.merge"),
                ({"old": ended(OLD, 1, **{"from": "ItemEntity.hurt"})}, {}, "ended from ItemEntity.hurt"),
                ({"old": ended(OLD, 1, time=1010)}, {}, "aged from 5950 to 6000 in 10 ticks")):
            with self.subTest(text):
                self.build([row for row in {**good, **change}.values() if row], **options)
                self.assert_result(2, "something is missing or unexplained", text)

    def test_other_types_are_never_explained(self):
        self.build([line("end", 31, reason="DISCARDED", type="minecraft:cow", **{"from": "Mob.checkDespawn"})],
                   first=lambda entity: [entity("minecraft:cow", 31)])
        self.assert_result(2, "no rule for its end from Mob.checkDespawn")

    def test_incomplete_record_or_no_loss_teaches_nothing(self):
        self.build([fell(), merged(), ended(OLD, 1)], closed=False)
        self.assert_result(2, "OPEN The entity record of process 2 is not complete")
        self.build([], first=lambda entity: [])
        self.assert_result(2, "STRICT RESULT, unchanged: PASSED", "OPEN No entity vanished outside the site")


class EntityLifeFilesTest(unittest.TestCase):
    def test_block_states_compare_without_order(self):
        self.assertEqual(entity_life.state("Block{a:b}[y=1,x=2]"), entity_life.state("a:b[x=2,y=1]"))
        self.assertNotEqual(entity_life.state("a:b[x=2]"), entity_life.state("a:b[x=1]"))
        self.assertEqual("00000000-0000-0000-ffff-ffff00000001", entity_life.name((0, 0, -1, 1)))

    def test_watcher_only_reads(self):
        source = (REPO / "src/entitylife/java/dev/afterfall/EntityLifeWatch.java").read_text(encoding="utf8")
        for text in ("AF_ZCT_LIFE closed part={} lines={} full={}", "AF_ZCT_LIFE {} part={} time={} uuid={} type={}"):
            self.assertIn(text, source)
        for text in ("setCanceled", "setBlock", "setItem(", "discard(", "addFreshEntity", "addRegionTicket", "setDeltaMovement"):
            self.assertNotIn(text, source)
        self.assertNotIn("entitylife", (REPO / "build.gradle").read_text(encoding="utf8"))

    def test_run_is_the_same_save_check_plus_the_watcher(self):
        def read(name):
            return (REPO / f"tools/{name}").read_text(encoding="utf8")

        script, setup, accepted = read("alpha3-entity-life.sh"), read("alpha3-entity-life.init.gradle"), read("alpha3-same-save-guns.sh")
        for kind in ("sha256sum", "sha512sum", "neo_version=21.1.262", "cdn.modrinth.com", "--zct-only"):
            lines = [[row for row in text.splitlines() if kind in row and not row.startswith("#")] for text in (script, accepted)]
            self.assertTrue(lines[0])
            self.assertEqual(*lines)
        self.assertLess(script.index("!= github-hosted"), script.index("gradlew"))
        options = [text[text.index("onboardAccessibility"):text.rindex("'''")]
                   for text in (setup, read("alpha3-same-save-guns.init.gradle"))]
        self.assertEqual(*options)
        frozen = (REPO / growth_control.FROZEN).read_text(encoding="utf8")
        self.assertIn('WORLD = "zct-same";', same_save_guns.derive(frozen))


if __name__ == "__main__":
    unittest.main()
