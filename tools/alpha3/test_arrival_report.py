"""Offline checks for the fixed spectator windows."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from arrival_report import check_errors, report, spectator_windows

# Copied from the real 20261226-105604 sky client log, as printed by its replay.
REAL_FIRST = ("[26Dec2026 11:56:14.763] [modloading-sync-worker/ERROR] [net.neoforged.fml.javafmlmod.FMLModContainer/]: "
              "Exception caught during firing event: Found unused register callbacks, see logs")
REAL_FAILED = ("[26Dec2026 11:56:16.654] [modloading-sync-worker/ERROR] [net.neoforged.neoforge.registries.GameData/]: "
               "Failed to register some entries, see suppressed exceptions for details")
# Made up from the reported message and the NeoForge 21.1.235 GameData source.
CALLBACKS =("[26Dec2026 11:56:14.763] [main/ERROR] [AbstractRegistrate/]: "
             "Found unused register callbacks during RegisterEvent dispatch for modid create")
ROLLBACK = "[26Dec2026 11:56:15.000] [main/ERROR] [GameData/]: Rolling back to VANILLA state"


def client_log():
    return "\n".join(f"ARRIVAL window={i} spectator=true pos=(1835.5, 77.0, 6912.5) ready=true "
                     f"Summary[frames={i}]" for i in (1, 2, 3))


class ReportTests(unittest.TestCase):
    def test_name_failed_registration(self):
        info = "[26Dec2026 11:56:14.000] [main/INFO] [Mod/]: unused register callback in a harmless line"
        check_errors("client", info)
        with self.assertRaisesRegex(ValueError, "no visit to measure.*unused register callbacks.*11:56:14.763"):
            check_errors("client", "\n".join([info, CALLBACKS, ROLLBACK]))
        with self.assertRaisesRegex(ValueError, "no visit to measure.*unused register callbacks.*FMLModContainer"):
            check_errors("client", "\n".join([info, REAL_FIRST, REAL_FAILED, ROLLBACK]))
        with self.assertRaisesRegex(ValueError, "server failed during mod registration.*not recognized"):
            check_errors("server", ROLLBACK)
        # Every other error is still rejected, with or without a level marker.
        for line in (CALLBACKS, "[main/FATAL]: stop", "[Server thread/WARN]: Tried to load invalid item",
                     "Unknown registry key", "No component with type"):
            with self.subTest(line=line), self.assertRaisesRegex(ValueError, "Review game errors"):
                check_errors("client", info + "\n" + line)

    def test_registration_failure_explains_missing_client_mods(self):
        with TemporaryDirectory() as tmp:
            roots = [Path(tmp) / name for name in ("run", "runClient")]
            for root, log in zip(roots, ("All dimensions are saved", CALLBACKS + "\n" + ROLLBACK)):
                (root / "logs").mkdir(parents=True)
                (root / "logs/latest.log").write_text(log, encoding="utf8")
            with self.assertRaisesRegex(ValueError, "The client failed during mod registration"):
                report(*roots, radius=4, simulated=True)

    def test_reject_and_describe_wrong_windows(self):
        source = client_log()
        self.assertEqual(spectator_windows(source), [("1", "frames=1"), ("2", "frames=2"), ("3", "frames=3")])
        moved = source.replace("77.0", "80.0", 1)
        survival = source.replace("spectator=true", "spectator=false", 1)
        # Final window from the rejected vehicle visit fullPerfClaudeV20261226093336.
        head, last = source.rsplit("\n", 1)
        drifted = head + "\n" + last.replace(
            "1835.5, 77.0, 6912.5", "1853.2416868245725, 73.61953919530974, 6888.514784721517")
        for bad, detail in ((drifted, "1853.24"),(moved, "80.0"), (survival, "false"), (source.rsplit("\n", 1)[0], "'2'"),
                            ("", r"\[\]")):
            with self.subTest(detail=detail), self.assertRaisesRegex(ValueError, detail):
                spectator_windows(bad)


if __name__ == "__main__":
    unittest.main()
