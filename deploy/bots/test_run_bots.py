"""Tests of the bot runner (threat model T100, T101, T102 and the S12 failure rows). Docker is faked.

Run: python -m unittest discover -s deploy/bots -p "test_*.py"
"""
import subprocess
import tempfile
import unittest
from pathlib import Path

import run_bots
from run_bots import Judge, RunError

CODES = [Judge(f"bot-{i}", f"ABCD-EFGH-JKMN-PQRS-TVWX-{i:04d}".replace("0", "Z")) for i in range(1, 41)]


class FakeDocker:
    """Records every call; each container 'runs' by writing what its script says."""

    def __init__(self, exit_codes=None, log_text="", start_fails_for=None):
        self.calls = []
        self.exit_codes = exit_codes or {}
        self.log_text = log_text
        self.start_fails_for = start_fails_for
        self.mounted_code_files = []

    def __call__(self, args):
        self.calls.append(list(args))
        verb = args[0]
        if verb == "run":
            name = args[args.index("--name") + 1]
            if self.start_fails_for and name.endswith(self.start_fails_for):
                return subprocess.CompletedProcess(args, 125, "", "no such image")
            for i, a in enumerate(args):
                if a == "-v" and args[i + 1].endswith(":/run/ferforge/code:ro"):
                    host = args[i + 1][: -len(":/run/ferforge/code:ro")]
                    self.mounted_code_files.append(Path(host))
            return subprocess.CompletedProcess(args, 0, "id\n", "")
        if verb == "wait":
            judge = args[1].rsplit("-", 2)[-2] + "-" + args[1].rsplit("-", 1)[-1]
            return subprocess.CompletedProcess(args, 0, f"{self.exit_codes.get(judge, 0)}\n", "")
        if verb == "logs":
            return subprocess.CompletedProcess(args, 0, self.log_text, "")
        return subprocess.CompletedProcess(args, 0, "", "")


class RunBotsTest(unittest.TestCase):

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.results = Path(self.tmp.name, "results")
        self.lines = []

    def tearDown(self):
        self.tmp.cleanup()

    def go(self, docker, bots=3, **kw):
        return run_bots.run("ferforge-server", CODES, bots, results=self.results, docker=docker,
                            out=self.lines.append, run_id="t", **kw)

    def test_refuses_without_a_server_address(self):
        with self.assertRaises(RunError):
            run_bots.check_plan("  ", CODES, 3, 30, None)

    def test_the_command_line_has_no_default_server(self):
        with self.assertRaises(SystemExit):
            run_bots.main(["--codes", "x.csv", "--bots", "1"])

    def test_refuses_more_bots_than_codes(self):
        with self.assertRaisesRegex(RunError, "only 2 codes"):
            run_bots.check_plan("s", CODES[:2], 3, 30, None)

    def test_refuses_more_than_the_limit_unless_raised(self):
        with self.assertRaisesRegex(RunError, "limit of 30"):
            run_bots.check_plan("s", CODES, 31, 30, None)
        run_bots.check_plan("s", CODES, 31, 40, "net")

    def test_refuses_the_same_judge_twice(self):
        with self.assertRaisesRegex(RunError, "same judge"):
            run_bots.check_plan("s", [CODES[0], CODES[0]], 2, 30, None)

    def test_warns_when_many_bots_share_one_address(self):
        self.assertEqual([], run_bots.check_plan("s", CODES, 10, 30, None))
        self.assertEqual(1, len(run_bots.check_plan("s", CODES, 11, 30, None)))
        self.assertEqual([], run_bots.check_plan("s", CODES, 11, 30, "own-network"))

    def test_a_refused_plan_starts_no_container(self):
        docker = FakeDocker()
        with self.assertRaises(RunError):
            self.go(docker, bots=50)
        self.assertEqual([], docker.calls)

    def test_codes_go_as_read_only_files_never_in_the_command_line(self):
        docker = FakeDocker()
        self.assertEqual(0, self.go(docker))
        runs = [c for c in docker.calls if c[0] == "run"]
        self.assertEqual(3, len(runs))
        for call in runs:
            text = " ".join(call)
            for judge in CODES:
                self.assertNotIn(judge.code, text)
            self.assertIn("FERFORGE_ENROLL_CODE_FILE=/run/ferforge/code", text)
            self.assertNotIn("FERFORGE_ENROLL_CODE=", text)
            self.assertIn("--read-only", call)
            self.assertIn("ALL", call)

    def test_code_files_are_deleted_and_containers_removed_at_the_end(self):
        docker = FakeDocker()
        self.go(docker)
        self.assertEqual(3, len(docker.mounted_code_files))
        for f in docker.mounted_code_files:
            self.assertFalse(f.exists())
            self.assertFalse(f.parent.exists())
        removed = [c[2] for c in docker.calls if c[:2] == ["rm", "-f"]]
        self.assertEqual(3, len(removed))

    def test_cleans_up_when_a_start_fails_halfway(self):
        docker = FakeDocker(start_fails_for="bot-2")
        with self.assertRaisesRegex(RunError, "bot-2 did not start"):
            self.go(docker)
        removed = [c[2] for c in docker.calls if c[:2] == ["rm", "-f"]]
        self.assertEqual(["ferforge-bot-t-bot-1"], removed)
        for f in docker.mounted_code_files:
            self.assertFalse(f.exists())

    def test_fails_when_a_code_shows_in_an_output_and_names_no_code(self):
        docker = FakeDocker(log_text="enrolling with " + CODES[1].code)
        self.assertEqual(1, self.go(docker))
        report = "\n".join(self.lines)
        self.assertIn("FAILED", report)
        for judge in CODES:
            self.assertNotIn(judge.code, report)

    def test_finds_a_code_written_without_dashes(self):
        self.assertEqual(["x"], run_bots.leaked(CODES, {"x": CODES[0].code.replace("-", "").lower()}))

    def test_a_refused_bot_makes_the_run_fail_and_is_counted(self):
        docker = FakeDocker(exit_codes={"bot-2": 3})
        self.assertEqual(1, self.go(docker))
        self.assertIn("bots ending well: 2 of 3", "\n".join(self.lines))

    def test_private_addresses_are_masked_in_the_report(self):
        self.assertEqual("server 100.x.x.x", run_bots.mask("server 100.101.7.8"))

    def test_reads_the_organizer_codes_file(self):
        f = Path(self.tmp.name, "codes.csv")
        f.write_text("judgeId,ownTeam,code\nbot-1,,AAAA-BBBB\n\nbot-2,team-a,CCCC-DDDD\n", encoding="utf-8")
        self.assertEqual([Judge("bot-1", "AAAA-BBBB"), Judge("bot-2", "CCCC-DDDD")], run_bots.read_codes(f))

    def test_a_line_without_a_code_is_refused(self):
        f = Path(self.tmp.name, "codes.csv")
        f.write_text("judgeId,ownTeam,code\nbot-1,,\n", encoding="utf-8")
        with self.assertRaises(RunError):
            run_bots.read_codes(f)


if __name__ == "__main__":
    unittest.main()
