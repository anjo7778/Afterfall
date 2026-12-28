"""Offline checks on small synthetic saves. No game files are read."""
from contextlib import redirect_stdout
from importlib.util import find_spec
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zlib

import save_check


SHOP = (-14, 65, 3)
CRATE = (-10, 65, 3)
BOX = (-16, 64, 0, -1, 67, 15)


@unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build synthetic saves")
class SaveCheckTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def world(self, name, *, blocks=None, shop=None, crate=None, extra=(), status="minecraft:full",
              seed=7211, packs=("vanilla", "file/no-tacz"), mods=("zct_cities",), player=True):
        """One chunk at (-1, 0) with a stone section, some stairs, a shop barrel and an opened crate."""
        from nbtlib import Compound, File, Int, List, Long, LongArray, String

        world = self.root / name
        (world / "region").mkdir(parents=True)
        data = Compound({"WorldGenSettings": Compound({"seed": Long(seed)}),
                         "DataPacks": Compound({"Enabled": List[String](map(String, packs))})})
        if player:
            data["Player"] = Compound({"Inventory": List[Compound]([self.stack("minecraft:bread", 2)])})
        listed = [Compound({"ModId": String(m), "ModVersion": String("1")}) for m in mods]
        File({"Data": data, "fml": Compound({"LoadingModList": List[Compound](listed)})},
             gzipped=True).save(world / "level.dat")

        cells = [0] * 4096
        cells[5] = 1  # Local (5, 0, 0), world (-11, 64, 0).
        cells[4095] = 2  # The far corner uses the sign bit region of the last long.
        for index, value in (blocks or {}).items():
            cells[index] = value
        longs = []
        for i in range(0, 4096, 16):
            value = sum(v << (4 * n) for n, v in enumerate(cells[i:i + 16]))
            longs.append(value - (1 << 64) if value >= 1 << 63 else value)
        palette = [Compound({"Name": String("minecraft:stone")}),
                   Compound({"Name": String("minecraft:oak_stairs"),
                             "Properties": Compound({"facing": String("north")})}),
                   Compound({"Name": String("minecraft:air")}),
                   Compound({"Name": String("minecraft:oak_stairs"),
                             "Properties": Compound({"facing": String("south")})})]
        section = Compound({"Y": Int(4), "block_states": Compound({
            "palette": List[Compound](palette), "data": LongArray(longs)})})
        if shop is None:
            shop = {"LootTable": String("zct:shop"), "LootTableSeed": Long(42)}
        if crate is None:
            crate = {"Items": List[Compound]([self.stack("minecraft:emerald", 1)])}
        entities = [self.entity(SHOP, shop), self.entity(CRATE, crate), *extra]
        chunk = File({"Status": String(status), "xPos": Int(-1), "zPos": Int(0),
                      "sections": List[Compound]([section]),
                      "block_entities": List[Compound]([e for e in entities if e])})
        self.write_region(world / "region/r.-1.0.mca", chunk)
        return world

    @staticmethod
    def write_region(path, chunk):
        """Save one record in the slot of chunk (-1, 0)."""
        out = BytesIO()
        chunk.write(out)
        packed = zlib.compress(out.getvalue())
        region = bytearray(8192)
        region[4 * 31:4 * 31 + 4] = (2).to_bytes(3, "big") + b"\x01"
        region += (len(packed) + 1).to_bytes(4, "big") + b"\x02" + packed
        path.write_bytes(region)

    def glued(self, name, *places, kind="simulated:honey_glue", size=3, speed=0):
        """The shop world with entities at the given places. The Size field is made up."""
        from nbtlib import Compound, Double, File, Int, IntArray, List, String

        entities = [Compound({"id": String(kind), "Pos": List[Double](map(Double, place)), "Size": Int(size),
                              "Motion": List[Double](map(Double, (0, speed, 0)))}) for place in places]
        world = self.world(name)
        (world / "entities").mkdir()
        self.write_region(world / "entities/r.-1.0.mca",
                          File({"Position": IntArray([-1, 0]), "Entities": List[Compound](entities)}))
        return world

    @staticmethod
    def stack(name, count):
        from nbtlib import Compound, Int, String

        return Compound({"id": String(name), "count": Int(count)})

    @staticmethod
    def entity(pos, values, kind="minecraft:barrel"):
        from nbtlib import Compound, Int, String

        if values is False:
            return None
        return Compound({"id": String(kind), **{k: Int(v) for k, v in zip("xyz", pos)}, **values})

    def items(self, *stacks):
        from nbtlib import Compound, List

        return {"Items": List[Compound]([self.stack(*s) for s in stacks])}

    def run_check(self, before, after, **options):
        out = StringIO()
        with redirect_stdout(out):
            problems = save_check.check(before, after, **options)
        return problems, out.getvalue()

    def assert_problem(self, text, before, after, **options):
        problems, _ = self.run_check(before, after, **options)
        self.assertEqual(1, len(problems), problems)
        self.assertIn(text, problems[0])

    def test_unchanged_save_passes(self):
        problems, out = self.run_check(self.world("a"), self.world("b"), buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("1024 positions", out)
        self.assertIn("'minecraft:bread': 2", out)

    def test_level_changes_fail(self):
        a = self.world("a")
        self.assert_problem("generation settings", a, self.world("seed", seed=1))
        self.assert_problem("data packs", a, self.world("packs", packs=("vanilla",)))
        self.assert_problem("['create']", a, self.world("mods", mods=("zct_cities", "create")))

    def test_missing_metadata_is_refused(self):
        """Minecraft omits DataPacks while a world still has the default configuration. That is never a pass."""
        import nbtlib

        good = self.world("good")
        for name, gone, text in (("packs", ["DataPacks"], "Missing enabled data pack list in"),
                                 ("mods", ["fml"], "Missing mod list in"),
                                 ("both", ["DataPacks", "fml"], "Missing mod list and enabled data pack list in")):
            world = self.world(name)
            level = nbtlib.load(world / "level.dat")
            for key in gone:
                del (level if key == "fml" else level["Data"])[key]
            level.save(world / "level.dat", gzipped=True)
            for pair in ((world, good), (good, world)):
                with self.subTest(name), self.assertRaises(ValueError) as caught:
                    self.run_check(*pair)
                message = str(caught.exception)
                self.assertIn(text, message)
                self.assertIn("level.dat.Data.DataPacks: " + ("absent" if "DataPacks" in gone else "Enabled[2]"), message)
                self.assertIn("level.dat.fml: " + ("absent" if "fml" in gone else "LoadingModList[1]"), message)
                for value in ("7211", "no-tacz", "zct_cities", "minecraft:bread"):
                    self.assertNotIn(value, message.split("level.dat", 1)[1])  # Skip the random folder name.
        for name, options in (("no_packs", {"packs": ()}), ("no_mods", {"mods": ()})):
            with self.subTest(name), self.assertRaisesRegex(ValueError, "Missing"):
                self.run_check(good, self.world(name, **options))

    def test_overlay_with_gun_mod_fails(self):
        mods = ("zct_cities", "tacz")
        self.assert_problem("overlay", self.world("a", mods=mods), self.world("b", mods=mods))
        clean = [self.world(n, mods=mods, packs=("vanilla",)) for n in "cd"]
        self.assertEqual([], self.run_check(*clean)[0])

    def test_player_data_required_unless_server(self):
        a, b = self.world("a"), self.world("b", player=False)
        self.assert_problem("No single-player data", a, b)
        problems, out = self.run_check(a, b, server_saves=True)
        self.assertEqual([], problems)
        self.assertIn("Player data not checked", out)

    def test_loot_seed_table_and_reset_fail(self):
        from nbtlib import Long, String

        a = self.world("a")
        for name, table, seed in (("seed", "zct:shop", 43), ("table", "zct:office", 42)):
            changed = self.world(name, shop={"LootTable": String(table), "LootTableSeed": Long(seed)})
            self.assert_problem("Loot at", a, changed)
        reset = self.world("reset", crate={"LootTable": String("zct:shop")})
        self.assert_problem("Loot at", a, reset)

    def test_opened_container_must_be_listed(self):
        a = self.world("a")
        b = self.world("b", shop=self.items(("minecraft:bread", 1)))
        self.assert_problem("Loot at", a, b)
        problems, out = self.run_check(a, b, touched=[SHOP])
        self.assertEqual([], problems)
        self.assertIn("{'minecraft:bread': 1}", out)
        self.assert_problem("still holds", a, self.world("c"), touched=[SHOP])
        self.assert_problem("No container at (0, 0, 0)", a, self.world("d"), touched=[(0, 0, 0)])

    def test_replay_compares_rolled_contents(self):
        rolls = [self.world(n, shop=self.items(("minecraft:bread", c))) for n, c in (("a", 1), ("b", 1), ("c", 2))]
        self.assertEqual([], self.run_check(rolls[0], rolls[1])[0])
        self.assert_problem("Contents at", rolls[0], rolls[2])

    def test_missing_and_new_containers_fail(self):
        a = self.world("a")
        self.assert_problem("missing or changed type", a, self.world("b", crate=False))
        extra = self.entity((-9, 65, 3), self.items())
        self.assert_problem("New container", a, self.world("c", extra=[extra]))

    def test_no_containers_is_not_a_pass(self):
        empty = [self.world(n, shop=False, crate=False) for n in "ab"]
        self.assert_problem("nothing was compared", *empty)

    def test_building_changes_fail(self):
        a = self.world("a")
        self.assert_problem("first at (-11, 64, 0)", a, self.world("state", blocks={5: 3}), buildings=[BOX])
        self.assert_problem("1 changed blocks", a, self.world("corner", blocks={4095: 0}),
                            buildings=[BOX, (-2, 79, 15, -1, 79, 15)])
        outside = self.world("outside", blocks={4095: 0})
        self.assertEqual([], self.run_check(a, outside, buildings=[BOX])[0])

    def test_building_block_entities(self):
        old = self.entity((-8, 65, 3), {}, "create:depot")
        a = self.world("a", extra=[old])
        self.assert_problem("block entities", a, self.world("b"), buildings=[BOX])
        from nbtlib import Int
        spun = self.entity((-8, 65, 3), {"Speed": Int(4)}, "create:depot")
        problems, out = self.run_check(a, self.world("c", extra=[spun]), buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("1 with different data [(-8, 65, 3)]", out)

    def vehicle(self, name, *, item="createbigcannons:big_cartridge", count=1, power=2, material="north",
                speed=0, slot="HeldItem", drop=()):
        """The shop world plus a depot holding a cartridge and a plated copycat."""
        from nbtlib import Compound, Float, Int, String

        stack = Compound({"id": String(item), "count": Int(count),
                          "components": Compound({"createbigcannons:power": Int(power)})})
        depot = {"Speed": Float(speed), slot: Compound({"Item": stack, "Angle": Int(speed)})}
        depot = {k: v for k, v in depot.items() if k not in drop}
        copycat = {"Material": Compound({"Name": String("railways:plated_locometal"),
                                         "Properties": Compound({"facing": String(material)})})}
        return self.world(name, extra=[self.entity((-8, 65, 3), depot, "create:depot"),
                                       self.entity((-7, 65, 3), copycat, "create:copycat")])

    def test_changed_values_are_reported_by_field(self):
        problems, out = self.run_check(self.vehicle("a"), self.vehicle("b", speed=16), buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("REVIEW create:depot Speed changed in 1 places", out)
        self.assertIn("REVIEW create:depot HeldItem.Angle changed", out)
        problems, out = self.run_check(self.vehicle("c"), self.vehicle("d", drop=("Speed",)), buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("REVIEW create:depot Speed removed", out)

    def test_directions_are_listed_with_the_block_state(self):
        from nbtlib import Float

        places = ((-11, 64, 0), (-10, 64, 0), (-9, 64, 0))  # Stairs facing north, north and south.
        worlds = []
        for name, yaws in (("a", (180, 180, 180)), ("b", (90, 90, 0))):
            mounts = [self.entity(p, {"CannonYaw": Float(yaw)}, "createbigcannons:cannon_mount")
                      for p, yaw in zip(places, yaws)]
            worlds.append(self.world(name, extra=mounts, blocks={5: 1, 6: 1, 7: 3}))
        problems, out = self.run_check(*worlds, buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("CannonYaw changed in 3 places", out)
        self.assertIn("2x Float(180.0) to Float(90.0), block minecraft:oak_stairs[facing=north], "
                      "first at (-11, 64, 0)", out)
        self.assertIn("1x Float(180.0) to Float(0.0), block minecraft:oak_stairs[facing=south], "
                      "first at (-9, 64, 0)", out)

    def test_unchanged_directions_are_compared_with_the_block(self):
        """Values that did not change are listed too, so an old wrong direction cannot stay hidden."""
        from nbtlib import Float, String

        extra = [self.entity((-11, 64, 0), {"CannonYaw": Float(180)}, "createbigcannons:cannon_mount"),
                 self.entity((-10, 64, 0), {"CannonYaw": Float(-90)}, "createbigcannons:cannon_mount"),
                 self.entity((-9, 64, 0), {"Facing": String("south")}, "createbigcannons:cannon"),
                 self.entity((-8, 64, 0), {"Facing": String("south")}, "createbigcannons:cannon")]
        worlds = [self.world(name, extra=extra, blocks={5: 1, 6: 1, 7: 3, 8: 0}) for name in "ab"]
        problems, out = self.run_check(*worlds, buildings=[BOX])
        self.assertEqual([], problems)
        for label in ("first", "second"):
            self.assertIn(f"Directions in {label} save, createbigcannons:cannon_mount CannonYaw: 1 agree with the "
                          "block, 1 differ\n  (-10, 64, 0) stores 270.0, block faces north", out)
            # The last cannon sits on stone, which has no direction, so it is not counted.
            self.assertIn(f"Directions in {label} save, createbigcannons:cannon Facing: 1 agree with the block, 0 differ", out)

    def test_pack_files(self):
        def world(name, pack, text):
            result = self.world(name, packs=("vanilla", "file/" + pack))
            (result / "datapacks" / pack / "data").mkdir(parents=True)
            (result / "datapacks" / pack / "data/table.json").write_text(text)
            return result

        a = world("a", "af3-no-tacz", "{}")
        for name, text, expected in (("same", "{}", "are identical, 1 files"), ("other", "[]", "differ: ['data/table.json']")):
            problems, out = self.run_check(a, world(name, "no-tacz", text))
            self.assertEqual(1, len(problems), problems)  # A new name stays a failure either way.
            self.assertIn("Enabled data packs changed", problems[0])
            self.assertIn("Pack files of file/af3-no-tacz and file/no-tacz " + expected, out)
        self.assert_problem("1 changed files, first data/table.json", a, world("edited", "af3-no-tacz", "[]"))
        self.assertIn("not compared", self.run_check(self.world("c"), self.world("d"))[1])

    def test_lost_items_and_materials_fail(self):
        a = self.vehicle("a")
        for name, options in (("gone", {"drop": ("HeldItem",)}), ("item", {"item": "minecraft:stone"}),
                              ("power", {"power": 1}), ("material", {"material": "south"})):
            with self.subTest(name):
                self.assert_problem("lost or altered stored", a, self.vehicle(name, **options), buildings=[BOX])
        self.assert_problem("('createbigcannons:big_cartridge', 1)", self.vehicle("two", count=2),
                            self.vehicle("one"), buildings=[BOX])

    def test_moved_item_is_not_a_loss(self):
        problems, out = self.run_check(self.vehicle("a"), self.vehicle("b", slot="Output"), buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("HeldItem removed", out)
        self.assertIn("Output added", out)

    def test_opened_container_may_be_emptied_inside_building(self):
        a, b = self.world("a"), self.world("b", crate=self.items())
        self.assertEqual([], self.run_check(a, b, touched=[CRATE], buildings=[BOX])[0])
        problems, _ = self.run_check(a, b, buildings=[BOX])
        self.assertTrue(any("lost or altered stored" in p for p in problems), problems)

    def test_invalid_inputs_are_rejected(self):
        a, b = self.world("a"), self.world("b")
        with self.assertRaisesRegex(ValueError, "same save"):
            self.run_check(a, a)
        for box, text in (((0, 64, 0, 1, 64, 1), "full chunk"), ((-1, 64, 0, -2, 64, 1), "ordered"),
                          ((-16, 80, 0, -1, 80, 1), "no saved section"), ((-1, 79, 15, -1, 79, 15), "empty")):
            with self.subTest(text), self.assertRaisesRegex(ValueError, text):
                self.run_check(a, b, buildings=[box])
        with self.assertRaisesRegex(ValueError, "No full overworld chunks"):
            self.run_check(a, self.world("partial", status="minecraft:features"))

    def test_lost_chunk_fails(self):
        a, b = self.world("a"), self.world("b")
        old = save_check.full_chunks(a)
        with redirect_stdout(StringIO()):
            self.assertIn("1 full chunks lost", save_check.check_chunks(old, {})[0])
            self.assertEqual([], save_check.check_chunks(old, save_check.full_chunks(b)))

    def test_lost_glue_fails(self):
        """Blocks, loot and block entities stay the same, but the vehicle would fall apart."""
        left, right = (-8.5, 65.0, 3.5), (-6.5, 65.0, 3.5)
        a = self.glued("a", left, right)
        problems, out = self.run_check(a, self.glued("same", right, left, speed=1), buildings=[BOX])
        self.assertEqual([], problems)
        self.assertIn("Glue entities 2 to 2", out)
        self.assert_problem("1 glue entities lost or changed, first simulated:honey_glue at (-6.5, 65.0, 3.5)",
                            a, self.glued("lost", left), buildings=[BOX])
        problems, out = self.run_check(a, self.glued("smaller", left, right, size=1))
        self.assertEqual(1, len(problems), problems)
        self.assertIn("2 glue entities lost", problems[0])
        self.assertIn("Changed fields of that glue entity ['Size']", out)
        self.assert_problem("2 glue entities lost", a, self.world("none"))
        self.assertEqual([], self.run_check(self.world("before"), self.glued("more", left))[0])
        self.assertEqual([], self.run_check(self.glued("mob", left, kind="minecraft:zombie"), self.world("no_mob"))[0])

    def test_find_unopened_containers(self):
        import find_loot
        from nbtlib import String

        far = self.entity((-2, 70, 9), {"LootTable": String("zct:shop")})
        longer = self.entity((-3, 70, 9), {"LootTable": String("zct:shop/back")})
        world = self.world("a", extra=[far, longer])
        near_shop = [(SHOP, "minecraft:barrel", "zct:shop", 42), ((-2, 70, 9), "minecraft:barrel", "zct:shop", 0)]
        self.assertEqual(near_shop, find_loot.find(world, {"zct:shop"}))
        self.assertEqual(near_shop[::-1], find_loot.find(world, {"zct:shop"}, (0, 9)))
        out = StringIO()
        with redirect_stdout(out):
            self.assertEqual(0, find_loot.main([str(world), "zct:shop", "--limit", "1"]))
            self.assertEqual(1, find_loot.main([str(world), "zct:absent"]))
        self.assertIn("-14 65 3  minecraft:barrel  zct:shop  seed 42", out.getvalue())
        self.assertIn("2 unopened containers found, 1 listed", out.getvalue())

    def test_command_exit_codes(self):
        a, b, c = self.world("a"), self.world("b"), self.world("c", blocks={5: 3})
        box = ["--building", *map(str, BOX)]
        for world, extra, code, text in ((b, box, 0, "PASS"), (c, box, 1, "FAIL Building"),
                                         (c, [], 0, "blocks were not compared")):
            out = StringIO()
            with redirect_stdout(out):
                self.assertEqual(code, save_check.main([str(a), str(world), *extra]))
            self.assertIn(text, out.getvalue())


if __name__ == "__main__":
    unittest.main()
