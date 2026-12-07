"""Tests of check_package.py (threat model T96, T97, T98, T99). Each planted problem must be caught,
and a clean app folder must pass.

Run: python -m unittest discover -s packaging/windows -p "test_*.py"
"""
import hashlib
import tempfile
import unittest
import zipfile
from pathlib import Path

import check_package

PATTERN = "maxdepth=20;tn.fss.ferforge.common.dto.*;java.util.ImmutableCollections$*;!*"
CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23"


class CheckPackageTest(unittest.TestCase):

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.pom = self.root / "pom.xml"
        self.pom.write_text(f"<project><properties><ferforge.serialFilter>{PATTERN}</ferforge.serialFilter>"
                            "</properties></project>", encoding="utf-8")
        self.apps = self.root / "out" / "apps"
        self.app = self.apps / "FerForgeJudge"
        self.make_clean_app()

    def tearDown(self):
        self.tmp.cleanup()

    def make_clean_app(self):
        (self.app / "app").mkdir(parents=True)
        (self.app / "runtime" / "bin" / "server").mkdir(parents=True)
        (self.app / "runtime" / "conf").mkdir(parents=True)
        (self.app / "runtime" / "release").write_text('JAVA_VERSION="25"\n', encoding="utf-8")
        (self.app / "runtime" / "bin" / "server" / "jvm.dll").write_bytes(b"MZ")
        (self.app / "runtime" / "conf" / "net.properties").write_text("a=b\n", encoding="utf-8")
        (self.app / "FerForgeJudge.exe").write_bytes(b"MZ")
        (self.app / "FerForgeJudge.ico").write_bytes(b"\0")
        (self.app / "README-FIRST.txt").write_text("Double-click the .exe\n", encoding="utf-8")
        (self.app / "app" / ".jpackage.xml").write_text("<jpackage-state/>", encoding="utf-8")
        (self.app / "app" / "FerForgeJudge.cfg").write_text(
            "[JavaOptions]\njava-options=-Djdk.serialFilter=" + PATTERN.replace("$", "\\$") + "\n", encoding="utf-8")
        self.jar("ferforge-judge-app.jar", {"tn/fss/ferforge/judge/JudgeApp.class": b"\xca\xfe",
                                            "grids/hackathon-jury.json": b'{"id":"g"}'})

    def jar(self, name, entries):
        with zipfile.ZipFile(self.app / "app" / name, "w") as z:
            for entry, data in entries.items():
                z.writestr(entry, data)

    def problems(self, wsbs=(), sums=None):
        return check_package.check(self.apps, self.pom, list(wsbs), sums)

    def assertCaught(self, fragment, problems):
        self.assertTrue(any(fragment in p for p in problems), f"expected '{fragment}' in {problems}")

    # T96

    def test_a_clean_app_folder_passes(self):
        self.assertEqual([], self.problems())

    def test_two_versions_of_one_library_are_caught(self):
        # a stale build left the old jar beside the new one; Java may load the old one
        self.jar("ferforge-common-0.1.0-SNAPSHOT.jar", {"a.class": b"\xca\xfe"})
        self.jar("ferforge-common-0.2.0-SNAPSHOT.jar", {"a.class": b"\xca\xfe"})
        problems = check_package.check_app(self.app, PATTERN)
        self.assertTrue(any("two versions of ferforge-common" in p for p in problems), problems)

    def test_a_codes_file_is_caught(self):
        (self.app / "app" / "s12-codes.csv").write_text("judgeId,ownTeam,code\n", encoding="utf-8")
        self.assertCaught("secret-shaped", self.problems())

    def test_an_env_file_is_caught(self):
        (self.app / ".env").write_text("X=1\n", encoding="utf-8")
        self.assertCaught("secret-shaped", self.problems())

    def test_a_key_file_is_caught_even_inside_the_runtime(self):
        (self.app / "runtime" / "server-key.pk8").write_bytes(b"\0")
        self.assertCaught("secret-shaped", self.problems())

    def test_a_copied_ferforge_profile_folder_is_caught(self):
        (self.app / "app" / ".ferforge").mkdir()
        (self.app / "app" / ".ferforge" / "judge.properties").write_text("k=v\n", encoding="utf-8")
        self.assertCaught("secrets, key, source-control", self.problems())

    def test_a_secrets_folder_and_a_git_folder_are_caught(self):
        (self.app / "secrets").mkdir()
        (self.app / "secrets" / "notes.txt").write_text("x", encoding="utf-8")
        (self.app / ".git").mkdir()
        (self.app / ".git" / "HEAD").write_text("ref", encoding="utf-8")
        found = self.problems()
        self.assertEqual(2, sum("secrets, key, source-control" in p for p in found))

    def test_a_properties_file_outside_the_runtime_is_caught(self):
        (self.app / "app" / "organizer.properties").write_text("k=v\n", encoding="utf-8")
        self.assertCaught("not on the list", self.problems())

    def test_a_code_in_a_text_file_is_caught_and_not_printed(self):
        (self.app / "README-FIRST.txt").write_text("your code: " + CODE + "\n", encoding="utf-8")
        found = self.problems()
        self.assertCaught("one-time code", found)
        self.assertFalse(any(CODE in p for p in found))

    def test_a_code_inside_a_jar_resource_is_caught(self):
        self.jar("extra.jar", {"config/judge.json": ('{"code":"' + CODE + '"}').encode()})
        self.assertCaught("extra.jar!config/judge.json", self.problems())

    def test_a_secret_named_entry_inside_a_jar_is_caught(self):
        self.jar("extra.jar", {"secrets/app.env": b"X=1"})
        self.assertCaught("extra.jar!secrets/app.env", self.problems())

    def test_test_classes_inside_a_jar_are_caught(self):
        self.jar("extra.jar", {"tn/fss/ferforge/judge/OutboxTest.class": b"\xca\xfe"})
        self.assertCaught("test code", self.problems())

    def test_a_missing_runtime_is_caught(self):
        (self.app / "runtime" / "bin" / "server" / "jvm.dll").unlink()
        self.assertCaught("no bundled Java runtime", self.problems())

    def test_a_loose_file_next_to_the_apps_is_caught(self):
        (self.apps / "codes-backup.txt").write_text("x", encoding="utf-8")
        self.assertCaught("loose file", self.problems())

    # T99

    def test_a_launcher_without_the_filter_is_caught(self):
        (self.app / "app" / "FerForgeJudge.cfg").write_text("[JavaOptions]\n", encoding="utf-8")
        self.assertCaught("expected one -Djdk.serialFilter", self.problems())

    def test_a_filter_whose_dollar_was_lost_is_caught(self):
        (self.app / "app" / "FerForgeJudge.cfg").write_text(
            "[JavaOptions]\njava-options=-Djdk.serialFilter=" + PATTERN.replace("$*", "*") + "\n", encoding="utf-8")
        self.assertCaught("differs from the pom", self.problems())

    def test_a_filter_without_the_final_refusal_is_caught(self):
        (self.app / "app" / "FerForgeJudge.cfg").write_text(
            "[JavaOptions]\njava-options=-Djdk.serialFilter=" + PATTERN.replace(";!*", "").replace("$", "\\$") + "\n",
            encoding="utf-8")
        self.assertCaught("differs from the pom", self.problems())

    # T97

    def wsb(self, folders, name="clean-pc.wsb"):
        mapped = "".join(f"<MappedFolder><HostFolder>{h}</HostFolder><ReadOnly>{r}</ReadOnly></MappedFolder>"
                         for h, r in folders)
        path = self.root / "out" / name
        path.write_text(f"<Configuration><MappedFolders>{mapped}</MappedFolders></Configuration>", encoding="utf-8")
        return path

    def test_a_read_only_map_of_the_app_folders_passes(self):
        self.assertEqual([], self.problems([self.wsb([(self.apps.resolve(), "true")])]))

    def test_a_writable_map_is_caught(self):
        self.assertCaught("not read-only", self.problems([self.wsb([(self.apps.resolve(), "false")])]))
        self.assertCaught("not read-only", self.problems([self.wsb([(self.apps.resolve(), "")])]))

    def test_a_second_folder_is_caught(self):
        found = self.problems([self.wsb([(self.apps.resolve(), "true"), (self.root, "true")])])
        self.assertCaught("maps 2 folders", found)

    def test_a_secrets_folder_is_caught(self):
        found = self.problems([self.wsb([(self.root / "secrets", "true")])])
        self.assertCaught("secrets, key or source-control", found)
        self.assertCaught("other than the app folders", found)

    def test_a_whole_user_folder_is_caught(self):
        self.assertCaught("whole user folder", self.problems([self.wsb([("C:\\Users\\someone", "true")])]))

    # T98

    def sums_for(self, *zips):
        lines = []
        for z in zips:
            lines.append(hashlib.sha256(z.read_bytes()).hexdigest() + "  " + z.name)
        path = self.root / "out" / "SHA256SUMS.txt"
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return path

    def test_matching_sums_pass_and_a_changed_zip_is_caught(self):
        z = self.root / "out" / "FerForgeJudge.zip"
        z.write_bytes(b"zip one")
        sums = self.sums_for(z)
        self.assertEqual([], self.problems(sums=sums))
        z.write_bytes(b"zip changed")
        self.assertCaught("does not match", self.problems(sums=sums))

    def test_an_unlisted_zip_is_caught(self):
        z = self.root / "out" / "FerForgeJudge.zip"
        z.write_bytes(b"zip one")
        sums = self.sums_for(z)
        (self.root / "out" / "Other.zip").write_bytes(b"x")
        self.assertCaught("Other.zip is not listed", self.problems(sums=sums))


if __name__ == "__main__":
    unittest.main()
