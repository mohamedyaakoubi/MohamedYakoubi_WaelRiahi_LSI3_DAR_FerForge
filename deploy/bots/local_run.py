"""A whole bot run on one PC, with no other machine (design F20, N8): a server container, the organizer
tool in a container, and N judge bots, each its own container with its own address on a private
Docker network. Nothing leaves the PC.

Steps: build the two images; start the server with a fresh organizer code (made here, kept in an
owner-only file, never printed); enroll the organizer, create the demo event, issue N judge codes into
a temporary codes file, open a round; start the bots with run_bots.py; save the organizer's status
and progress; remove every container, the network and the temporary files.

Usage (from the repository root, after `./mvnw -pl server,judge-bot,organizer-app -am package`):

    python deploy/bots/local_run.py [--bots N] [--results DIR]

The summary is written to DIR/summary.txt (default out/bot-runs/local-RUN-ID).
"""
from __future__ import annotations

import argparse
import os
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_bots  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
# The same pinned runtime image as the server and the bot (threat model T17).
JRE = "eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c"
ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789"  # the server's code alphabet (Codes.ALPHABET)


def docker(*args: str, check: bool = True) -> subprocess.CompletedProcess:
    done = subprocess.run(["docker", *args], capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and done.returncode != 0:
        raise SystemExit(f"docker {args[0]} failed: {done.stderr.strip()[:400]}")
    return done


def new_code() -> str:
    letters = "".join(secrets.choice(ALPHABET) for _ in range(24))
    return "-".join(letters[i:i + 4] for i in range(0, 24, 4))


def wait_ready(name: str, seconds: int = 120) -> str:
    for _ in range(seconds):
        logs = docker("logs", name, check=False)
        text = logs.stdout + logs.stderr
        if "Fer forge server ready" in text:
            return next(line for line in text.splitlines() if "Fer forge server ready" in line)
        if docker("inspect", "-f", "{{.State.Running}}", name, check=False).stdout.strip() != "true":
            raise SystemExit("the server container stopped:\n" + text[-1500:])
        time.sleep(1)
    raise SystemExit("the server did not say it was ready")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--bots", type=int, default=10)
    parser.add_argument("--results", type=Path)
    a = parser.parse_args()
    run_id = time.strftime("%Y%m%dT%H%M%SZ", time.gmtime())
    results = (a.results or REPO / "out" / "bot-runs" / f"local-{run_id}").resolve()
    results.mkdir(parents=True, exist_ok=True)
    tag = run_id.lower()
    net, server = f"ferforge-s12-{tag}", f"ferforge-s12-server-{tag}"
    report: list[str] = [f"Fer forge local bot run {run_id}: {a.bots} bots, each its own container on network {net}"]

    def say(line: str) -> None:
        print(line)
        report.append(line)

    for jar in ("server/target/ferforge-server.jar", "judge-bot/target/ferforge-judge-bot.jar",
                "organizer-app/target/ferforge-organizer.jar"):
        if not (REPO / jar).exists():
            raise SystemExit(f"missing {jar}: run ./mvnw -pl server,judge-bot,organizer-app -am package first")
    say("building images")
    docker("build", "-q", "-f", str(REPO / "deploy/server.Dockerfile"), "-t", "ferforge-server:s12-local", str(REPO))
    docker("build", "-q", "-f", str(REPO / "deploy/judge-bot.Dockerfile"), "-t", "ferforge-judge-bot:s12-local", str(REPO))

    work = Path(tempfile.mkdtemp(prefix="ferforge-local-"))
    os.chmod(work, 0o700)
    org_home = work / "organizer"
    org_home.mkdir()
    env_file = work / "organizer.env"
    fd = os.open(env_file, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        f.write("FERFORGE_ORGANIZER_CODE=" + new_code() + "\n")
    p = run_bots.docker_path

    def organizer(*args: str, with_code: bool = False) -> str:
        extra = ["--env-file", p(env_file)] if with_code else []
        done = docker("run", "--rm", "--network", net, *extra, "-e", f"FERFORGE_HOST={server}",
                      "-v", f"{p(org_home)}:/org", "-v", f"{p(REPO / 'events')}:/w/events:ro",
                      "-v", f"{p(REPO / 'grids')}:/w/grids:ro",
                      "-v", f"{p(REPO / 'organizer-app/target/ferforge-organizer.jar')}:/app/organizer.jar:ro",
                      JRE, "java", "-Duser.home=/org", "-jar", "/app/organizer.jar", *args, check=False)
        text = "\n".join(line for line in (done.stdout + done.stderr).splitlines() if "SLF4J" not in line)
        if done.returncode != 0:
            raise SystemExit(f"organizer {args[0]} failed: {text[-600:]}")
        return text

    code = 1
    try:
        docker("network", "create", net)
        docker("run", "-d", "--name", server, "--network", net, "--env-file", p(env_file),
               "-e", f"FERFORGE_RMI_HOSTNAME={server}", "-e", "FERFORGE_DATA=/data/s12-local", "ferforge-server:s12-local")
        say(wait_ready(server))
        say("organizer: " + organizer("enroll", with_code=True))
        say("organizer: " + organizer("create-event", "/w/events/demo-hackathon.json").splitlines()[0])
        judges = [f"bot-{i}" for i in range(1, a.bots + 1)]
        say("organizer: " + organizer("issue-codes", "/org/codes.csv", "--hours", "2", *judges).split(";")[0])
        say("organizer: " + organizer("open-round", "R1", "900").splitlines()[0])

        codes = run_bots.read_codes(org_home / "codes.csv")
        code = run_bots.run(server, codes, a.bots, network=net, image="ferforge-judge-bot:s12-local",
                            results=results, extra_env={"FERFORGE_PAUSE_MS": "200", "FERFORGE_STAY_S": "6"},
                            out=say, run_id=tag)
        say("\norganizer status:\n" + organizer("status"))
        say("\norganizer progress:\n" + organizer("progress"))
        server_logs = docker("logs", server, check=False)
        leaks = run_bots.leaked(codes, {"server output": server_logs.stdout + server_logs.stderr,
                                        "report": "\n".join(report)})
        if leaks:
            say("FAILED: a code was found in: " + ", ".join(leaks))
            code = 1
        else:
            say("no code found in the server's output or this report")
    finally:
        docker("rm", "-f", "-v", server, check=False)
        docker("network", "rm", net, check=False)
        shutil.rmtree(work, ignore_errors=True)
        (results / "summary.txt").write_text("\n".join(report) + "\n", encoding="utf-8")
        print(f"summary written to {results / 'summary.txt'}")
    return code


if __name__ == "__main__":
    sys.exit(main())
