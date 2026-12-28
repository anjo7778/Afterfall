"""Offline checks for candidate_jar.py on invented sources and JARs. No game, Gradle or real JAR is used."""
from contextlib import redirect_stdout
from io import BytesIO, StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import warnings
from zipfile import ZipFile

import candidate_jar

REPO = candidate_jar.REPO
CLASS = b"\xca\xfe\xba\xbe invented"
TOML = '[[mods]]\nmodId="{}"\nversion="1"\n'
PACKAGE = "dev/afterfall/"
FOUND = '[main/INFO]: Found mod file "{}" of type MOD with provider {{mods folder locator at /work/Afterfall/Afterfall/mods}}'


class CandidateTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.repo = Path(folder.name)
        for name in ("src/main/java/dev/afterfall/Afterfall.java", "src/enginefuel/java/dev/afterfall/EngineFuelSave.java",
                     "src/citystate/java/dev/afterfall/CityStateCheck.java", "src/cityfuel/java/dev/afterfall/CityFuelWatch.java",
                     "src/reopen/java/dev/afterfall/ReopenCheck.java", "src/main/resources/META-INF/neoforge.mods.toml",
                     "src/main/resources/pack.mcmeta", "LICENSE"):
            (self.repo / name).parent.mkdir(parents=True, exist_ok=True)
            (self.repo / name).write_text(name, encoding="utf8")
        self.good = {"META-INF/": b"", "META-INF/MANIFEST.MF": b"Manifest-Version: 1.0\n", "META-INF/LICENSE": b"LICENSE",
                     "META-INF/neoforge.mods.toml": TOML.format("afterfall").encode(),
                     "pack.mcmeta": b"src/main/resources/pack.mcmeta", PACKAGE + "Afterfall.class": CLASS,
                     PACKAGE + "Afterfall$1.class": CLASS, PACKAGE + "EngineFuelSave.class": CLASS,
                     PACKAGE + "EngineFuelSave$Engine.class": CLASS}

    def jar(self, entries, name="candidate.jar"):
        path = self.repo / name
        with warnings.catch_warnings():
            warnings.simplefilter("ignore")  # zipfile warns about the duplicate that one case writes on purpose.
            with ZipFile(path, "w") as archive:
                for entry, data in entries:
                    archive.writestr(entry, data)
        return path

    def classes(self, *names):
        folder = self.repo / "classes"
        for name in names:
            (folder / PACKAGE).mkdir(parents=True, exist_ok=True)
            (folder / PACKAGE / f"{name}.class").write_bytes(CLASS + name.encode())
        return folder

    def test_exact_candidate_passes(self):
        self.assertEqual([], candidate_jar.inspect(self.jar(self.good.items()), self.repo))

    def test_anything_else_is_rejected(self):
        inner = BytesIO()
        with ZipFile(inner, "w") as archive:
            archive.writestr("a", b"")

        def added(name, data=CLASS):
            return [*self.good.items(), (name, data)]

        def without(name):
            return [row for row in self.good.items() if not row[0].startswith(name)]

        toml = "META-INF/neoforge.mods.toml"
        for name, entries, text in (
                ("accepted fixture", added(PACKAGE + "CityStateCheck.class"), "Not a production class: dev/afterfall/CityStateCheck"),
                ("nested class of a fixture", added(PACKAGE + "ReopenCheck$1.class"), "Not a production class"),
                ("class of another mod", added("com/example/Other.class"), "Not a production class"),
                ("nested JAR", added("META-INF/jarjar/mod.jar", b"x"), "Nested archive"),
                ("renamed JAR", added("pack.bin", inner.getvalue()), "Nested archive"),
                ("bundled list", added("META-INF/jarjar/metadata.json", b"{}"), "Unexpected entry"),
                ("duplicate class", added(PACKAGE + "Afterfall.class"), "Duplicate entry"),
                ("build without the fix", without(PACKAGE + "EngineFuelSave"), "Missing class: dev/afterfall/EngineFuelSave"),
                ("missing resource", without("pack.mcmeta"), "Missing file: pack.mcmeta"),
                ("changed resource", [*without("pack.mcmeta"), ("pack.mcmeta", b"new")], "Differs from its source"),
                ("empty class", [*without(PACKAGE + "Afterfall.class"), (PACKAGE + "Afterfall.class", b"")], "Not a class file"),
                ("second mod", [*without(toml), (toml, (TOML.format("afterfall") + TOML.format("fix")).encode())], "only mod"),
                ("unfilled version", [*without(toml), (toml, TOML.format("afterfall").encode() + b'x="${y}"')], "unfilled")):
            with self.subTest(name):
                problems = candidate_jar.inspect(self.jar(entries), self.repo)
                self.assertTrue(any(text in problem for problem in problems), problems)

    def test_trial_jar_keeps_the_candidate_and_adds_only_the_fixtures(self):
        candidate, target = self.jar(self.good.items()), self.repo / "trial.jar"
        classes = self.classes("Afterfall", "EngineFuelSave", "CityStateCheck", "CityStateCheck$Stage", "CityFuelWatch")
        added = candidate_jar.make_trial(candidate, classes, target, self.repo)
        self.assertEqual({PACKAGE + name + ".class" for name in ("CityStateCheck", "CityStateCheck$Stage", "CityFuelWatch")},
                         set(added))
        with ZipFile(target) as archive:
            self.assertEqual([*self.good, *added], archive.namelist())
            self.assertEqual(CLASS, archive.read(PACKAGE + "Afterfall.class"))  # From the candidate, not the loose class.
        self.assertTrue(candidate_jar.inspect(target, self.repo))  # The test JAR can never pass as a candidate.
        with self.assertRaises(FileExistsError):
            candidate_jar.make_trial(candidate, classes, target, self.repo)

    def test_trial_refuses_bad_input(self):
        good, target = self.jar(self.good.items()), self.repo / "trial.jar"
        bad = self.jar([*self.good.items(), (PACKAGE + "CityFuelWatch.class", CLASS)], "bad.jar")
        classes = self.classes("Afterfall", "CityStateCheck")
        with self.assertRaisesRegex(ValueError, "Fixtures were not compiled: .*CityFuelWatch"):
            candidate_jar.make_trial(good, classes, target, self.repo)
        self.classes("CityFuelWatch")
        with self.assertRaisesRegex(ValueError, "rejected: Not a production class"):
            candidate_jar.make_trial(bad, classes, target, self.repo)
        self.classes("ReopenCheck")
        with self.assertRaisesRegex(ValueError, "Unknown compiled class"):
            candidate_jar.make_trial(good, classes, target, self.repo)
        self.assertFalse(target.exists())

    def test_origin_needs_the_jar_alone(self):
        good = FOUND.format(candidate_jar.TRIAL)
        other = FOUND.format("create-1.21.1-6.0.10.jar")
        self.assertEqual([], candidate_jar.check_origin(f"{other}\n{good}"))
        for name, log in (("nothing", other), ("loose classes", good.replace("mods folder locator", "userdev locator")),
                          ("loose classes as well", f"{good}\n{FOUND.format('main')}"),
                          ("two copies",f"{good}\n{FOUND.format('afterfall-0.1.0.jar')}")):
            with self.subTest(name):
                self.assertEqual(1, len(candidate_jar.check_origin(log)))
        with redirect_stdout(StringIO()):
            self.assertEqual(5, candidate_jar.main(["origin", str(self.repo / "missing.log")]))

    def test_scripts_stay_separate_and_hosted(self):
        def read(name):
            return (REPO / name).read_text(encoding="utf8")

        self.assertEqual({"dev/afterfall/EngineFuelSave"}, candidate_jar.sources(REPO, candidate_jar.PRODUCTION[1:]))
        self.assertEqual({"dev/afterfall/CityStateCheck", "dev/afterfall/CityFuelWatch"},
                         candidate_jar.sources(REPO, candidate_jar.FIXTURES))
        self.assertNotIn("candidate", read("build.gradle"))
        package, trial = read("tools/alpha3-candidate-jar.sh"), read("tools/alpha3-candidate-trial.sh")
        for script in (package, trial):
            self.assertIn("!= github-hosted", script)
        self.assertNotIn("runClient", package)
        self.assertIn("inspect", package)
        for text in ("--simulated", 'state_check.py "$root" --exit "$client"', 'city_fuel_check.py "$root"', "origin",
                     "-I tools/alpha3-candidate-trial.init.gradle -I tools/alpha3-state.init.gradle -I tools/alpha3-state-fuel.init.gradle"):
            self.assertIn(text, trial)
        build = read("tools/alpha3-candidate.init.gradle")
        self.assertEqual(1, build.count("srcDir"))
        self.assertIn("srcDir 'src/enginefuel/java'", build)
        setup = read("tools/alpha3-candidate-trial.init.gradle")
        self.assertIn(candidate_jar.TRIAL, setup)
        self.assertNotIn("srcDir", setup)


if __name__ == "__main__":
    unittest.main()
