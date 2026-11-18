"""Run with Python 3 + Docker Compose; no containers or real credentials required."""
import copy
import importlib.util
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("megapro_setup", ROOT / "scripts/megapro/configure-megapro.py")
setup = importlib.util.module_from_spec(spec)
spec.loader.exec_module(setup)


class ConfigurationTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="megapro-config-test-")
        self.addCleanup(self.temp.cleanup)
        self.app = Path(self.temp.name) / "app"
        self.app.mkdir()
        shutil.copyfile(ROOT / "docker-compose.prod.yml", self.app / "docker-compose.prod.yml")
        self.original = (
            "POSTGRES_DB=validation\nPOSTGRES_USER=validation\n"
            "POSTGRES_PASSWORD='not-a-real-database-password'\nAPP_PORT=18080\n"
            "DU_JWT_SECRET='fixture-only-$literal'\n"
            "UNRELATED_MULTILINE='line one\nline two'\n"
            "MEGAPRO_DB_ENABLED=false\nMEGAPRO_DB_PASSWORD='old-fixture-only'\n"
        )
        (self.app / ".env").write_bytes(self.original.encode("utf-8"))
        self.project = "esyllabus-config-validation"

    def test_real_compose_preserves_special_characters_and_other_settings(self):
        before = setup.read_config(self.app, self.project, self.app / ".env")
        samples = [
            "Fixture-only!$DOLLAR${BRACED}$$#%=0",
            "Fixture-only!'single\"double\\backslash\\",
            "Fixture-only!\\'\\\"literal\\n\\t Қазақша",
            " Fixture-only! leading and trailing space ",
        ]
        previous = self.original
        for password in samples:
            values = dict(setup.SETTINGS, MEGAPRO_DB_PASSWORD=password)
            previous = setup.render_env(previous, values)
            candidate = self.app / ".env.candidate"
            candidate.write_bytes(previous.encode("utf-8"))
            after = setup.read_config(self.app, self.project, candidate)
            setup.validate_change(before, after, values)
            setup.validate_interpolation(self.app, self.project, candidate, values)
            self.assertEqual(previous.count(setup.BEGIN), 1)
            self.assertIn("UNRELATED_MULTILINE='line one\nline two'", previous)

    def test_validation_failure_keeps_original_file_and_no_backup(self):
        backup_root = Path(self.temp.name) / "backups"
        with mock.patch.object(setup, "validate_change", side_effect=setup.SetupError("fixture validation failure")):
            with self.assertRaises(setup.SetupError):
                setup.configure(self.app, backup_root, self.project, "Fixture-only!123")
        self.assertEqual((self.app / ".env").read_text(encoding="utf-8"), self.original)
        self.assertFalse(backup_root.exists())
        self.assertEqual(list(self.app.glob(".megapro-env-*")), [])

    def test_success_backs_up_exact_bytes_and_replaces_file(self):
        # Windows has no chown; content/Compose checks still use actual files/CLI.
        with mock.patch.object(setup.os, "chown", create=True):
            backup = setup.configure(self.app, Path(self.temp.name) / "backups", self.project, "Fixture-only!123")
        self.assertEqual((backup / "env.backup").read_bytes(), self.original.encode("utf-8"))
        config = setup.read_config(self.app, self.project, self.app / ".env")
        self.assertEqual(config["services"]["app"]["environment"]["MEGAPRO_DB_PASSWORD"], "Fixture-only!123")
        self.assertEqual(list(self.app.glob(".megapro-env-*")), [])

    def test_other_setting_changes_are_rejected(self):
        before = setup.read_config(self.app, self.project, self.app / ".env")
        values = dict(setup.SETTINGS, MEGAPRO_DB_PASSWORD="Fixture-only!123")
        after = copy.deepcopy(before)
        after["services"]["app"]["environment"].update(values)
        after["services"]["postgres"]["environment"]["POSTGRES_DB"] = "unexpected"
        with self.assertRaises(setup.SetupError):
            setup.validate_change(before, after, values)

    def test_existing_edited_block_is_not_removed(self):
        values = dict(setup.SETTINGS, MEGAPRO_DB_PASSWORD="Fixture-only!123")
        original = setup.render_env(self.original, values) + "POSTGRES_DB=changed\n"
        with self.assertRaises(setup.SetupError):
            setup.render_env(original, values)


if __name__ == "__main__":
    unittest.main(verbosity=2)
