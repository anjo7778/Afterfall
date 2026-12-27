"""Offline checks with small made-up JARs. No third-party files are read."""
from contextlib import redirect_stdout
import gzip
from importlib.util import find_spec
import io
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import zipfile

import loot_check


def jar(files):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as archive:
        for name, data in files.items():
            archive.writestr(name, data if isinstance(data, (str, bytes)) else json.dumps(data))
    return out.getvalue()


def toml(mod, *needs):
    text = f'[[mods]]\nmodId="{mod}"\nversion="1"\n'
    for name, spec in needs:
        text += f'[[dependencies.{mod}]]\nmodId="{name}"\ntype="required"\nversionRange="{spec}"\n'
    return text


def table(*entries):
    return {"type": "minecraft:chest", "pools": [{"rolls": 1, "entries": list(entries)}]}


def item(name):
    return {"type": "minecraft:item", "name": name}


def nested(name):
    return {"type": "minecraft:loot_table", "value": name}


def template(*names):
    return gzip.compress(b"".join(b"\x08\x00\x09LootTable" + len(n).to_bytes(2, "big") + n.encode() for n in names))


META = "META-INF/neoforge.mods.toml"
ZCT = {META: toml("zct_cities", ("neoforge", "[21.1.200,)"), ("minecraft", "[1.21.1]")),
       "data/zct/structure/base.nbt": template("zct:gun", "zct:gun", "minecraft:chests/simple_dungeon"),
       "data/zct/loot_table/gun.json": table(item("tacz:rifle"), item("minecraft:bread"))}
TACZ = {META: toml("tacz"), "assets/tacz/lang/en_us.json": {"item.tacz.rifle": "Rifle"}}


PATH = "data/zct/loot_table/epic_police.json"
POLICE = {META: toml("zct_cities"), "data/zct/structure/police.nbt": template("zct:epic_police"),
          PATH: table(item("lrtactical:flash_shield"), item("minecraft:bow"))}
SHIELD = table(item("minecraft:shield"), item("minecraft:bow"))
MCMETA = {"pack": {"pack_format": 48, "description": ""}}


def pack(contents):
    return {"pack.mcmeta": MCMETA, PATH: contents}


class LootCheckTests(unittest.TestCase):
    def problems(self, *jars, neoforge="21.1.262"):
        files = loot_check.Files()
        for number, contents in enumerate(jars):
            files.add(f"{number}.jar", jar(contents))
        with redirect_stdout(StringIO()):
            return loot_check.check(files, neoforge)

    def test_complete_profile_is_clean(self):
        self.assertEqual([], self.problems(ZCT, TACZ))

    def test_missing_item_mod_breaks_the_table_and_its_containers(self):
        self.assertEqual(["FAIL table zct:gun would not load: tacz:rifle",
                          "FAIL 2 containers in structure files use unavailable table zct:gun"], self.problems(ZCT))

    def test_missing_nested_table_and_old_folder(self):
        extra = {**ZCT, "data/zct/loot_table/more.json": table(nested("tacz:epic"), nested("minecraft:x"))}
        self.assertEqual(["REVIEW zct:more refers to unavailable table tacz:epic"], self.problems(extra, TACZ))
        old = {**TACZ, "data/tacz/loot_tables/epic.json": table()}
        self.assertIn("old loot_tables folder", self.problems(extra, old)[0])
        new = {**TACZ, "data/tacz/loot_table/epic.json": table()}
        self.assertEqual([], self.problems(extra, new))

    def test_load_conditions(self):
        lights = {"type": "neoforge:mod_loaded", "modid": "zct_lights"}
        modifier = {"neoforge:conditions": [lights], "type": "neoforge:add_table", "table": "zct:none"}
        mod = {**ZCT, "data/zct/loot_modifiers/a.json": modifier}
        found = self.problems(mod, TACZ)
        self.assertEqual(["OFF 1 loot modifiers need missing mod zct_lights, first zct:a"], found)
        present = {**modifier, "neoforge:conditions": [{"type": "neoforge:not", "value": {**lights, "modid": "tacz"}}]}
        found = self.problems({**ZCT, "data/zct/loot_modifiers/a.json": present}, TACZ)
        self.assertEqual(["REVIEW 1 loot modifiers are off although their mods are present: ['zct:a']"], found)
        self.assertIn("unavailable table zct:none", self.problems(mod, TACZ, {META: toml("zct_lights")})[0])
        gone = {**ZCT, "data/zct/loot_table/gun.json": {**table(), "neoforge:conditions": [lights]}}
        self.assertIn("FAIL 2 containers", self.problems(gone, TACZ)[0])
        for condition, expected in (({"type": "neoforge:not", "value": lights}, True),
                                    ({"type": "neoforge:or", "values": [lights, {"type": "x:y"}]}, None),
                                    ({"type": "neoforge:and", "values": [lights, {"type": "x:y"}]}, False)):
            self.assertIs(expected, loot_check.enabled(condition, {"tacz"}))

    def test_requirements_and_loader_range(self):
        self.assertIn("FAIL zct_cities requires neoforge", self.problems(ZCT, TACZ, neoforge="21.1.199")[0])
        needy = {META: toml("tacz", ("somelib", "[1,)")), **{k: v for k, v in TACZ.items() if k != META}}
        self.assertEqual(["FAIL tacz requires missing mod somelib [1,)"], self.problems(ZCT, needy))
        for version, spec, expected in (("21.1.262", "[21.1.228,)", True), ("21.1.262", "[21.0,21.1.262)", False),
                                        ("1.21.1", "[1.21,1.21.1]", True), ("1.21.1", "1.21.1", True),
                                        ("21.1.262", "21.1.228", True), ("21.1.262", "21.1.300", None),
                                        ("1.21.1", "~1.21", None)):
            self.assertIs(expected, loot_check.in_range(version, spec))

    def test_forbidden_mod_may_still_be_required(self):
        """From clean-20261226-160431: the internal Afterfall build needs Point Blank, which is excluded."""
        internal = {META: toml("afterfall", ("pointblank", "[2.1.0]"))}
        self.assertEqual(["FAIL afterfall requires missing mod pointblank [2.1.0]"], self.problems(ZCT, TACZ, internal))
        self.assertEqual([], self.problems(ZCT, TACZ))  # The control folder leaves that build out.

    def test_versions_between_mods(self):
        def needs(kind, spec):
            return {META: toml("addon") + f'[[dependencies.addon]]\nmodId="lib"\ntype="{kind}"\nversionRange="{spec}"\n'}

        def lib(version):
            return {META: toml("lib").replace('version="1"', f'version="{version}"')}

        for kind, spec, version, expected in (
                ("required", "[6.0.10,)", "6.0.10", None), ("required", "[6.0.10,)", "6.0.9", "FAIL addon requires lib"),
                ("optional", "[2,)", "1.8.1+neoforge", "FAIL addon optionally uses lib"),
                ("required", "[1.8,)", "1.8.1+neoforge", None), ("required", "*", "x", None),
                # Create 6.0.10 and the Ponder it bundles, from control-version-20261226-161909.
                ("required", "[1.0.82,)", "1.0.82+mc1.21.1", None),
                ("required", "[1.0.83,)", "1.0.82+mc1.21.1", "FAIL addon requires lib"),
                ("required", "[1.0,1.0.82]", "1.0.82+mc1.21.1", "REVIEW cannot compare addon"),
                ("required", "[1.0.82]", "1.0.82+mc1.21.1", "REVIEW cannot compare addon"),
                ("required", "[1.0.82,)", "1.0.82-beta", "REVIEW cannot compare addon"),
                ("required", "[1.0.82,)", "1.0.82+rc1", "REVIEW cannot compare addon"),
                ("incompatible", "[1,2)", "1.5", "FAIL addon is declared incompatible"),
                ("incompatible", "[1,2)", "2.5", None), ("discouraged", "[1,2)", "1.5", "REVIEW addon is declared")):
            with self.subTest(kind=kind, spec=spec, version=version):
                found = self.problems(ZCT, TACZ, needs(kind, spec), lib(version))
                self.assertEqual(int(bool(expected)), len(found), found)
                self.assertTrue(not expected or found[0].startswith(expected), found)
        for kind in ("optional", "incompatible", "discouraged"):
            self.assertEqual([], self.problems(ZCT, TACZ, needs(kind, "[1,)")))  # Absent is fine.
        # One usable copy among several bundled libraries is enough.
        self.assertEqual([], self.problems(ZCT, TACZ, needs("required", "[2,)"), lib("2.1"), lib("1.0")))

    def test_ids_behind_switched_off_modifiers(self):
        lights = {"type": "neoforge:mod_loaded", "modid": "zct_lights"}
        part = {**item("tacz:rifle"), "functions": [
            {"function": "minecraft:set_custom_data", "tag": '{AttachmentId:"zct_lights:lamp"}'}]}
        mod = {**ZCT, "data/zct/loot_table/lights.json": table(nested("zct:inner")),
               "data/zct/loot_table/inner.json": table(part),
               "data/zct/loot_modifiers/a.json": {"neoforge:conditions": [lights], "table": "zct:lights"}}
        found = self.problems(mod, TACZ)
        self.assertEqual(2, len(found), found)
        self.assertIn("OFF 1 loot modifiers need missing mod zct_lights", found[0])
        self.assertIn("OFF 1 undefined attachments ids for zct_lights", found[1])
        for used in ({"data/zct/loot_table/live.json": table(nested("zct:inner"))},
                     {"data/zct/structure/b.nbt": template("zct:inner")}):
            found = self.problems({**mod, **used}, TACZ)
            self.assertTrue(any(p.startswith("REVIEW no attachments") for p in found), found)

    def test_trace_through_tables_and_modifiers(self):
        tacz = {"type": "neoforge:mod_loaded", "modid": "tacz"}

        def modifier(target, *conditions):
            return {"type": "neoforge:add_table", "table": "zct:epic_police", "neoforge:conditions": list(conditions),
                    "conditions": [{"condition": "neoforge:loot_table_id", "loot_table_id": target}]}

        files = loot_check.Files()
        files.add("zct.jar", jar({
            **POLICE, "data/zct/loot_table/tier.json": table(item("minecraft:bow")),
            "data/zct/loot_table/locker.json": table(nested("zct:tier")),
            "data/zct/loot_table/other.json": table(), "data/zct/structure/b.nbt": template("zct:locker", "zct:other"),
            "data/zct/loot_modifiers/on.json": modifier("zct:tier"),
            "data/zct/loot_modifiers/off.json": modifier("zct:other", tacz)}))
        self.assertEqual(["zct:epic_police", "zct:locker", "zct:tier"],
                         loot_check.trace(files, "zct:epic_police", {"zct_cities"}))

    def test_bundled_jar_counts_as_installed(self):
        outer = {META: toml("bundle"), "META-INF/jarjar/tacz.jar": jar(TACZ)}
        self.assertEqual([], self.problems(ZCT, outer))

    def test_unknown_names_and_gun_ids_need_review(self):
        gun = {**item("tacz:rifle"), "functions": [
            {"function": "minecraft:set_custom_data", "tag": '{GunId:"tacz:ak47"}'}]}
        mod = {**ZCT, "data/zct/loot_table/gun.json": table(gun, item("tacz:typo"))}
        found = self.problems(mod, TACZ)
        self.assertEqual(2, len(found), found)
        self.assertIn("REVIEW item tacz:typo may not exist", found[0])
        self.assertIn("REVIEW no guns definitions for tacz were found at all, so 1 ids", found[1])

    def test_item_names_and_definitions_are_separate(self):
        mod = {**ZCT, "data/zct/loot_table/gun.json": table(item("tacz:plain"))}
        model = {**TACZ, "assets/tacz/models/item/plain.json": "{}"}
        self.assertIn("NAME item tacz:plain has a model", self.problems(mod, model)[0])
        files = loot_check.Files()
        files.add("zct.jar", jar(mod))
        files.add("tacz.jar", jar(TACZ))
        good = "TaCZ (tacz)\nLoaded 9 recipes\n"
        error = "Couldn't parse element ResourceKey[minecraft:root / minecraft:loot_table]:zct:gun - x\n"
        for log, expected in ((good, "NAME item tacz:plain loaded in the log"), (error + good, "REVIEW item"),
                              ("TaCZ (tacz)\n", "REVIEW item"), ("Loaded 9 recipes\n", "REVIEW item"),
                              (None, "REVIEW item")):
            with self.subTest(log), redirect_stdout(StringIO()):
                found = loot_check.check(files, "21.1.262", log=log)
                self.assertEqual(1, len(found), found)
                self.assertTrue(found[0].startswith(expected), found)

    def test_gun_names_and_definitions_are_separate(self):
        def gun(name):
            return {**item("tacz:rifle"), "functions": [
                {"function": "minecraft:set_custom_data", "tag": f'{{GunId:"tacz:{name}"}}'}]}

        mod = {**ZCT, "data/zct/loot_table/gun.json": table(gun("ak"), gun("plain"), gun("gone"))}
        folder = "assets/tacz/custom/default/"
        guns = {"data/tacz/index/guns/ak.json": '{"name": "gun.ak", /* note */ "url": "http://x"} // end',
                "data/tacz/index/guns/plain.json": {"name": "gun.plain"},
                "assets/tacz/lang/en_us.json": {"gun.ak": "AK"}}
        expected = ["REVIEW guns id tacz:gone has no definition, used by 1 loot files, first zct:gun",
                    "NAME guns id tacz:plain is defined but has no English name, used by 1 loot files, first zct:gun"]
        for bundled in ({folder + name: data for name, data in guns.items()}, {folder[:-1] + ".zip": jar(guns)}):
            self.assertEqual(expected, self.problems(mod, {**TACZ, **bundled}))
        with TemporaryDirectory() as extra:
            (Path(extra) / "pack.zip").write_bytes(jar(guns))
            files = loot_check.Files()
            files.add("zct.jar", jar(mod))
            files.add("tacz.jar", jar(TACZ))
            files.add_gun_packs(Path(extra))
            with redirect_stdout(StringIO()):
                self.assertEqual(expected, loot_check.check(files, "21.1.262"))

    def overridden(self, packs, *jars):
        """Check JARs with data packs given as file maps, lowest first."""
        files = loot_check.Files()
        for number, contents in enumerate(jars or (POLICE, TACZ)):
            files.add(f"{number}.jar", jar(contents))
        with TemporaryDirectory() as folder:
            for number, contents in enumerate(packs):
                path = Path(folder) / f"pack{number}.zip"
                path.write_bytes(jar(contents))
                files.above.append(loot_check.read_pack(path))
        out = StringIO()
        with redirect_stdout(out):
            return loot_check.check(files, "21.1.262"), out.getvalue()

    def test_override_fixes_the_unavailable_item(self):
        self.assertIn("FAIL table zct:epic_police would not load: lrtactical:flash_shield",
                      self.problems(POLICE, TACZ))
        problems, out = self.overridden([pack(SHIELD)])
        self.assertEqual([], problems)
        self.assertIn("overrides zct:epic_police from 0.jar. Original: lrtactical:flash_shield", out)
        self.assertIn("lrtactical:flash_shield to minecraft:shield", out)

    def test_override_reports_later_mod_changes(self):
        fixed = {**POLICE, PATH: table(item("minecraft:shield"), item("minecraft:bread"))}
        problems = self.overridden([pack(SHIELD)], fixed, TACZ)[0]
        self.assertTrue(any("Is it still needed" in p for p in problems), problems)
        more = {**POLICE, PATH: table(item("lrtactical:flash_shield"), item("minecraft:bow"), item("minecraft:bread"))}
        problems = self.overridden([pack(SHIELD)], more, TACZ)[0]
        self.assertEqual(1, len(problems), problems)
        self.assertIn("changes more in zct:epic_police", problems[0])
        gone = {META: toml("zct_cities"), "data/zct/structure/a.nbt": template("minecraft:x")}
        self.assertIn("overrides nothing", self.overridden([pack(SHIELD)], gone, TACZ)[0][0])

    def test_highest_pack_wins(self):
        bad = pack(table(item("absent:thing")))
        self.assertTrue(any(p.startswith("FAIL") for p in self.overridden([pack(SHIELD), bad])[0]))
        self.assertFalse(any(p.startswith("FAIL") for p in self.overridden([bad, pack(SHIELD)])[0]))

    def test_broken_packs(self):
        old = {"pack.mcmeta": MCMETA, PATH.replace("loot_table", "loot_tables"): SHIELD}
        nested_folder = {f"folder/{name}": data for name, data in pack(SHIELD).items()}
        for contents, text in (({PATH: SHIELD}, "no valid pack.mcmeta"), (nested_folder, "no valid pack.mcmeta"),
                               (old, "only reads loot_table"), ({**pack(SHIELD), PATH: "{"}, "not valid JSON")):
            with self.subTest(text):
                problems = self.overridden([contents])[0]
                self.assertTrue(any(p.startswith("FAIL") and text in p for p in problems), problems)
        other = {**pack(SHIELD), "pack.mcmeta": {"pack": {"pack_format": 15, "description": ""}}}
        self.assertIn("is for format 15", self.overridden([other])[0][0])

    def test_filters(self):
        def blocking(path):
            return {"pack.mcmeta": {**MCMETA, "filter": {"block": [{"namespace": "^zct$", "path": path}]}}}

        self.assertEqual(["FAIL 1 containers in structure files use unavailable table zct:epic_police"],
                         self.overridden([blocking("epic_police")])[0])
        self.assertIn("matches no loot file", self.overridden([blocking("renamed"), pack(SHIELD)])[0][0])
        self.assertEqual([], self.overridden([{**pack(SHIELD), **blocking("epic_police")}])[0])

    def fix_jar(self, ordering="AFTER", target="zct_cities", owner="fix", top="", contents=SHIELD):
        """A lowcodefml JAR with one loot table and a declared order."""
        return {META: f'modLoader="lowcodefml"\nloaderVersion="[1,)"\nlicense="x"\n{top}\n[[mods]]\nmodId="fix"\n'
                      f'version="1"\n[[dependencies.{owner}]]\nmodId="{target}"\ntype="required"\n'
                      f'versionRange="*"\nordering="{ordering}"\n', PATH: contents}

    def test_jar_override_loads_after_the_mod(self):
        for jars in ((POLICE, TACZ, self.fix_jar()), (self.fix_jar(), TACZ, POLICE)):
            self.assertEqual([], self.problems(*jars))  # File order must not matter.
        found = self.problems(POLICE, TACZ, self.fix_jar(contents=table(item("absent:x"), item("minecraft:bow"))))
        self.assertIn("FAIL table zct:epic_police would not load: absent:x", found)

    def test_jar_override_without_a_deciding_order_fails(self):
        cases = {"NONE": self.fix_jar("NONE"), "shown": self.fix_jar(top="showAsDataPack=true"),
                 "owner": self.fix_jar(owner="typo"), "target": self.fix_jar(target="tacz")}
        for label, fix in cases.items():
            with self.subTest(label):
                found = self.problems(POLICE, TACZ, fix)
                self.assertTrue(any(p.startswith("FAIL") and "does not decide" in p for p in found), found)
        found = self.problems(POLICE, TACZ, self.fix_jar("BEFORE"))
        self.assertIn("FAIL table zct:epic_police would not load: lrtactical:flash_shield", found)

    def test_order_through_another_mod_and_cycles(self):
        middle = {META: toml("tacz") + '[[dependencies.tacz]]\nmodId="zct_cities"\nordering="AFTER"\n'}
        self.assertEqual([], self.problems(POLICE, middle, self.fix_jar(target="tacz")))
        loop = {**POLICE, META: toml("zct_cities") + '[[dependencies.zct_cities]]\nmodId="fix"\nordering="AFTER"\n'}
        self.assertTrue(any("does not decide" in p for p in self.problems(loop, TACZ, self.fix_jar())))

    def test_log_shows_which_copy_won(self):
        files = loot_check.Files()
        for name, contents in (("zct.jar", POLICE), ("tacz.jar", TACZ), ("fix.jar", self.fix_jar())):
            files.add(name, jar(contents))
        good = "Loot fix (fix)\nLoaded 9 recipes\n"
        error = ("Couldn't parse element ResourceKey[minecraft:root / minecraft:loot_table]:zct:epic_police - "
                 "Unknown registry key lrtactical:flash_shield\n")
        broken = "Couldn't parse data file zct:epic_police from zct:loot_table/epic_police.json\n"
        out = StringIO()
        with redirect_stdout(out):
            self.assertEqual([], loot_check.check(files, "21.1.262"))
            self.assertEqual([], loot_check.check_log(files, good))
            self.assertIn("LOG CONFIRMS zct:epic_police", out.getvalue())
            for text, expected in ((error + good, "did not load"), (broken + good, "did not load"),
                                   ("Loot fix (fix)\n", "does not cover a world load"),
                                   ("Loaded 9 recipes\n", "does not list ['fix']"),
                                   (good + "Could not decode GlobalLootModifier with json id zct:a - error: x\n",
                                    "loot modifier zct:a did not load")):
                found = loot_check.check_log(files, text)
                self.assertEqual(1, len(found), found)
                self.assertIn(expected, found[0])

    def test_different_copies_between_jars(self):
        copy = {META: toml("afterfall"), PATH: SHIELD}
        problems = self.problems(POLICE, TACZ, copy)
        self.assertEqual(1, len(problems), problems)
        self.assertTrue(problems[0].startswith("FAIL"))
        self.assertIn("0.jar (lrtactical:flash_shield), 2.jar (loads)", problems[0])
        same = {META: toml("copy"), PATH: POLICE[PATH]}
        self.assertFalse(any("differs" in p for p in self.problems(POLICE, TACZ, same)))

    @unittest.skipUnless(find_spec("nbtlib"), "nbtlib required to build a synthetic save")
    def test_world_uses_enabled_order(self):
        from nbtlib import Compound, File, List, String

        for order, text in ((["vanilla", "mod_data", "file/fix.zip"], None),
                            (["vanilla", "file/fix.zip", "mod_data"], "listed before mod_data"),
                            (["vanilla", "mod_data"], "not enabled")):
            with self.subTest(order), TemporaryDirectory() as folder:
                world = Path(folder)
                (world / "datapacks").mkdir()
                (world / "datapacks/fix.zip").write_bytes(jar(pack(SHIELD)))
                listed = Compound({"Enabled": List[String](map(String, order))})
                File({"Data": Compound({"DataPacks": listed})}, gzipped=True).save(world / "level.dat")
                files = loot_check.Files()
                files.add("zct.jar", jar(POLICE))
                loot_check.world_packs(files, world)
                with redirect_stdout(StringIO()):
                    problems = loot_check.check(files, "21.1.262")
                if text:
                    self.assertTrue(any(text in p for p in problems), problems)
                    self.assertTrue(any("epic_police would not load" in p for p in problems), problems)
                else:
                    self.assertEqual([], problems)

    def test_command_with_repository_overlay(self):
        """The no-tacz folder is a real pack with a filter and three replacement tables."""
        overlay = Path(__file__).with_name("no-tacz")
        found = loot_check.read_pack(overlay)
        self.assertEqual([], found.problems)
        self.assertEqual(3, len(found.tables))
        with TemporaryDirectory() as folder:
            (Path(folder) / "zct.jar").write_bytes(jar(POLICE))
            out = StringIO()
            with redirect_stdout(out):
                self.assertEqual(1, loot_check.main([folder, "--neoforge", "21.1.262", "--pack", str(overlay)]))
            self.assertIn("filter removes 0 loot files", out.getvalue())

    def test_command(self):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            with self.assertRaisesRegex(ValueError, "No JARs"):
                loot_check.main([folder, "--neoforge", "21.1.262"])
            (root / "zct.jar").write_bytes(jar(ZCT))
            (root / "tacz.jar").write_bytes(jar(TACZ))
            for extra, code in (([], 0), (["--forbid", "pointblank"], 0), (["--trace", "zct:gun"], 0),
                                (["--require", "thirstwastaken2"], 1), (["--forbid", "tacz"], 1)):
                out = StringIO()
                with redirect_stdout(out):
                    self.assertEqual(code, loot_check.main([folder, "--neoforge", "21.1.262", *extra]))
                self.assertIn(f"{code} FAIL, 0 REVIEW", out.getvalue())


if __name__ == "__main__":
    unittest.main()
