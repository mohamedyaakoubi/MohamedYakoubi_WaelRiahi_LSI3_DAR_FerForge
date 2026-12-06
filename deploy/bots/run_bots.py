"""Starts judge bots in containers, one container per judge, against a given server (design F20, N8).

Each bot is a real judge: it enrolls with a one-time code from the organizer's codes file, evaluates
every team of the open round, sends signed heartbeats, and writes a results file. The codes never
appear on the screen, in a command line or in an environment variable: each code goes to its
container as a file in an owner-only temporary folder, mounted read-only (threat model T100). After
the run, every bot's output and results file is searched for every code.

Usage (from the repository root, after building the image deploy/judge-bot.Dockerfile):

    python deploy/bots/run_bots.py --server HOST --codes CODES.csv --bots N [options]

    --server HOST     the server's address as the bots reach it (required, no default: T101)
    --codes FILE      the codes file written by the organizer tool (judgeId,ownTeam,code)
    --bots N          how many bots to start (at most the number of codes, and at most --max)
    --max M           the largest number of bots allowed (default 30, the load target N2)
    --network NAME    a Docker network to join; each bot then has its own address on it
    --image NAME      the bot image (default ferforge-judge-bot)
    --results DIR     where the results files go (default out/bot-runs/RUN-ID)
    --scores K, --pause-ms MS, --stay-s S, --seed SEED   passed to every bot (see JudgeBot)

Exit code 0 when every bot ended with 0 and no code was found in any output.
"""
from __future__ import annotations

import argparse
import csv
import os
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Callable, Sequence

DEFAULT_MAX = 30
# Above this many bots behind one address, their heartbeats (one every 2 s each) reach the server's
# limit of 5 a second per address (threat model T13, T102).
SHARED_ADDRESS_LIMIT = 10
CODE_IN_CONTAINER = "/run/ferforge/code"
RESULTS_IN_CONTAINER = "/results"
PRIVATE_ADDRESS = re.compile(r"\b100\.\d{1,3}\.\d{1,3}\.\d{1,3}\b")


class RunError(Exception):
    """A reason to stop before any container starts, or a failed run; never holds a code."""


@dataclass(frozen=True)
class Judge:
    judge_id: str
    code: str


Docker = Callable[[Sequence[str]], subprocess.CompletedProcess]


def real_docker(args: Sequence[str]) -> subprocess.CompletedProcess:
    return subprocess.run(["docker", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")


def read_codes(path: Path) -> list[Judge]:
    """Reads the organizer's codes file; skips the header and blank lines. Prints nothing."""
    judges = []
    with path.open(encoding="utf-8", newline="") as f:
        for row in csv.reader(f):
            if not row or row[0].strip() in ("", "judgeId"):
                continue
            if len(row) < 3 or not row[2].strip():
                raise RunError(f"the codes file has a line without a code (judge {row[0].strip()!r})")
            judges.append(Judge(row[0].strip(), row[2].strip()))
    return judges


def check_plan(server: str, judges: list[Judge], bots: int, most: int, network: str | None) -> list[str]:
    """Refuses a run that would go wrong before any container starts (T101); returns warnings."""
    if not server.strip():
        raise RunError("give the server's address with --server; there is no default on purpose")
    if bots < 1:
        raise RunError("ask for at least one bot")
    if bots > most:
        raise RunError(f"{bots} bots asked, more than the limit of {most}; raise --max on purpose if this is wanted")
    if bots > len(judges):
        raise RunError(f"{bots} bots asked, but the codes file has only {len(judges)} codes")
    if len({j.judge_id for j in judges[:bots]}) != bots:
        raise RunError("the codes file names the same judge twice")
    warnings = []
    if network is None and bots > SHARED_ADDRESS_LIMIT:
        warnings.append(f"{bots} bots leave this PC through one address: above {SHARED_ADDRESS_LIMIT}, the server "
                        "drops some of their heartbeats (5 a second per address). Spread them over several PCs.")
    return warnings


def write_code_files(folder: Path, judges: list[Judge]) -> dict[str, Path]:
    """One file per judge, readable by its owner only; the folder too."""
    os.chmod(folder, stat.S_IRWXU)
    files = {}
    for judge in judges:
        path = folder / f"{judge.judge_id}.code"
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(judge.code)
        files[judge.judge_id] = path
    return files


def docker_path(path: Path) -> str:
    """A host path as `docker -v` wants it (forward slashes also on Windows)."""
    return str(path.resolve()).replace("\\", "/")


def run_args(name: str, judge: Judge, code_file: Path, results: Path, server: str, image: str,
             network: str | None, extra_env: dict[str, str], user: str | None) -> list[str]:
    args = ["run", "-d", "--name", name, "--label", "ferforge.role=judge-bot",
            "--read-only", "--tmpfs", "/tmp", "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
            "--memory", "256m",
            "-v", f"{docker_path(code_file)}:{CODE_IN_CONTAINER}:ro",
            "-v", f"{docker_path(results)}:{RESULTS_IN_CONTAINER}",
            "-e", f"FERFORGE_HOST={server}",
            "-e", f"FERFORGE_ENROLL_CODE_FILE={CODE_IN_CONTAINER}",
            "-e", f"FERFORGE_RESULT={RESULTS_IN_CONTAINER}/{judge.judge_id}.txt"]
    if network:
        args += ["--network", network]
    if user:
        args += ["--user", user]
    for key, value in extra_env.items():
        args += ["-e", f"{key}={value}"]
    return args + [image]


def leaked(judges: list[Judge], texts: dict[str, str]) -> list[str]:
    """Names of the outputs that contain any code (the codes themselves are never returned)."""
    found = []
    for label, text in texts.items():
        squashed = text.replace("-", "").upper()
        if any(j.code in text or j.code.replace("-", "").upper() in squashed for j in judges):
            found.append(label)
    return found


def mask(line: str) -> str:
    return PRIVATE_ADDRESS.sub("100.x.x.x", line)


def run(server: str, judges: list[Judge], bots: int, *, most: int = DEFAULT_MAX, network: str | None = None,
        image: str = "ferforge-judge-bot", results: Path, extra_env: dict[str, str] | None = None,
        docker: Docker = real_docker, out: Callable[[str], None] = print, run_id: str | None = None) -> int:
    for warning in check_plan(server, judges, bots, most, network):
        out("warning: " + warning)
    chosen = judges[:bots]
    run_id = run_id or time.strftime("%Y%m%dT%H%M%S", time.gmtime())
    results.mkdir(parents=True, exist_ok=True)
    user = f"{os.getuid()}:{os.getgid()}" if hasattr(os, "getuid") else None  # POSIX: keep 0600 files readable
    names = {j.judge_id: f"ferforge-bot-{run_id}-{j.judge_id}" for j in chosen}
    code_dir = Path(tempfile.mkdtemp(prefix="ferforge-codes-"))
    started: list[str] = []
    try:
        files = write_code_files(code_dir, chosen)
        for judge in chosen:
            done = docker(run_args(names[judge.judge_id], judge, files[judge.judge_id], results, server, image,
                                   network, extra_env or {}, user))
            if done.returncode != 0:
                raise RunError(f"bot {judge.judge_id} did not start: {mask(done.stderr.strip()[:300])}")
            started.append(names[judge.judge_id])
        out(f"{len(started)} bots started against {mask(server)} (run {run_id})")
        exits, texts = {}, {}
        for judge in chosen:
            waited = docker(["wait", names[judge.judge_id]])
            exits[judge.judge_id] = int(waited.stdout.strip() or "-1") if waited.returncode == 0 else -1
            logs = docker(["logs", names[judge.judge_id]])
            texts[f"{judge.judge_id} output"] = logs.stdout + logs.stderr
            result_file = results / f"{judge.judge_id}.txt"
            texts[f"{judge.judge_id} results file"] = (
                result_file.read_text(encoding="utf-8", errors="replace") if result_file.exists() else "")
        bad = leaked(judges, texts)
        for judge in chosen:
            summary = [line for line in texts[f"{judge.judge_id} results file"].splitlines()
                       if line.startswith(("accepted", "send-to-receipt", "send-to-ranking", "enrolled"))]
            out(f"{judge.judge_id}: exit {exits[judge.judge_id]}" + "".join("\n    " + mask(s) for s in summary))
        good = sum(1 for e in exits.values() if e == 0)
        out(f"bots ending well: {good} of {len(chosen)}; results in {results}")
        if bad:
            out("FAILED: a code was found in: " + ", ".join(bad))
            return 1
        out("no code found in any bot's output or results file")
        return 0 if good == len(chosen) else 1
    finally:
        for name in started:
            docker(["rm", "-f", name])
        shutil.rmtree(code_dir, ignore_errors=True)


def main(argv: Sequence[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Start judge bots in containers against one server.")
    parser.add_argument("--server", required=True)
    parser.add_argument("--codes", required=True, type=Path)
    parser.add_argument("--bots", required=True, type=int)
    parser.add_argument("--max", type=int, default=DEFAULT_MAX)
    parser.add_argument("--network")
    parser.add_argument("--image", default="ferforge-judge-bot")
    parser.add_argument("--results", type=Path)
    parser.add_argument("--scores")
    parser.add_argument("--pause-ms")
    parser.add_argument("--stay-s")
    parser.add_argument("--seed")
    a = parser.parse_args(argv)
    extra = {k: v for k, v in {"FERFORGE_SCORES": a.scores, "FERFORGE_PAUSE_MS": a.pause_ms,
                               "FERFORGE_STAY_S": a.stay_s, "FERFORGE_SEED": a.seed}.items() if v is not None}
    run_id = time.strftime("%Y%m%dT%H%M%S", time.gmtime())
    try:
        return run(a.server, read_codes(a.codes), a.bots, most=a.max, network=a.network, image=a.image,
                   results=a.results or Path("out", "bot-runs", run_id), extra_env=extra, run_id=run_id)
    except RunError as e:
        print("refused: " + str(e), file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
