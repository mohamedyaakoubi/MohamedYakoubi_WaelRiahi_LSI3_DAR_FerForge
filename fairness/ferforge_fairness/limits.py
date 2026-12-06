"""Checks an analysis request before any work (threat model T53, T54; ASVS v5.0.0-2.2.1, 2.2.3,
15.2.2, 15.3.5). Positive validation: every field must be present, of the exact type, within its
range, and nothing else may be there. The caps keep the worst case of one analysis small; the
reason of a refusal names the rule, never the data."""

from __future__ import annotations

import math
import re

MAX_TEAMS = 200
MAX_CRITERIA = 64
MAX_JUDGES = 300
MAX_EVALUATIONS = 20_000
MAX_MARKS_PER_EVALUATION = 64
MAX_ASSIGNED = 60_000
MAX_BOOTSTRAP_RUNS = 1_000
MAX_TENTHS = 1_000_000
MAX_GAP_MILLIS = 7 * 24 * 3600 * 1000

ID = re.compile(r"[A-Za-z0-9_-]{1,64}")


class InvalidRequest(Exception):
    """A request the analysis refuses; the message says which rule it broke."""


def _fields(item: dict, names: tuple) -> None:
    if not isinstance(item, dict):
        raise InvalidRequest("an item must be an object")
    for name in item:
        if name not in names:
            raise InvalidRequest("unexpected field " + str(name)[:64])
    for name in names:
        if name not in item:
            raise InvalidRequest("missing field " + name)


def _id(value, what: str) -> str:
    if not isinstance(value, str) or not ID.fullmatch(value):
        raise InvalidRequest(what + " must be 1 to 64 letters, digits, - or _")
    return value


def _whole(value, what: str, low: int, high: int) -> int:
    if type(value) is not int or not low <= value <= high:  # a bool is not a number here
        raise InvalidRequest("%s must be a whole number from %d to %d" % (what, low, high))
    return value


def _tenths(value, what: str) -> float:
    if type(value) not in (int, float) or not math.isfinite(value) or not 0 <= value <= MAX_TENTHS:
        raise InvalidRequest("%s must be a number from 0 to %d" % (what, MAX_TENTHS))
    return value


def _list(value, what: str, low: int, high: int, message: str | None = None) -> list:
    if not isinstance(value, list) or not low <= len(value) <= high:
        if isinstance(value, list) and len(value) > high and message:
            raise InvalidRequest(message)
        raise InvalidRequest("%s must list %d to %d items" % (what, low, high))
    return value


def check(request: dict) -> dict:
    """Returns the request unchanged when every rule holds; raises InvalidRequest otherwise."""
    _fields(request, ("roundId", "criteria", "teams", "evaluations", "assigned", "bootstrapRuns", "seed"))
    _id(request["roundId"], "roundId")
    _whole(request["bootstrapRuns"], "bootstrapRuns", 0, MAX_BOOTSTRAP_RUNS)
    _whole(request["seed"], "seed", 0, 2 ** 63 - 1)
    # sizes first, so a huge request costs nothing more than counting
    criteria = _list(request["criteria"], "criteria", 1, MAX_CRITERIA, "too many criteria (at most %d)" % MAX_CRITERIA)
    teams = _list(request["teams"], "teams", 1, MAX_TEAMS, "too many teams (at most %d)" % MAX_TEAMS)
    evaluations = _list(request["evaluations"], "evaluations", 0, MAX_EVALUATIONS,
                        "too many evaluations (at most %d)" % MAX_EVALUATIONS)
    assigned = _list(request["assigned"], "assigned", 0, MAX_ASSIGNED,
                     "too many assigned pairs (at most %d)" % MAX_ASSIGNED)

    criterion_ids = set()
    for c in criteria:
        _fields(c, ("id", "maxTenths"))
        if _id(c["id"], "criterion id") in criterion_ids:
            raise InvalidRequest("criterion " + c["id"] + " listed twice")
        criterion_ids.add(c["id"])
        _tenths(c["maxTenths"], "maxTenths")
    team_ids = set()
    for t in teams:
        _fields(t, ("id", "extraTenths"))
        if _id(t["id"], "team id") in team_ids:
            raise InvalidRequest("team " + t["id"] + " listed twice")
        team_ids.add(t["id"])
        _tenths(t["extraTenths"], "extraTenths")

    judges = set()
    seen = set()
    for e in evaluations:
        _fields(e, ("judgeId", "teamId", "totalTenths", "marks", "gapMillis"))
        judge = _id(e["judgeId"], "judge id")
        team = _id(e["teamId"], "team id")
        if team not in team_ids:
            raise InvalidRequest("evaluation of unknown team " + team)
        if (judge, team) in seen:
            raise InvalidRequest(judge + " evaluated " + team + " twice")
        seen.add((judge, team))
        judges.add(judge)
        _tenths(e["totalTenths"], "totalTenths")
        _whole(e["gapMillis"], "gapMillis", -1, MAX_GAP_MILLIS)
        marks = _list(e["marks"], "marks", 0, MAX_MARKS_PER_EVALUATION,
                      "too many marks in one evaluation (at most %d)" % MAX_MARKS_PER_EVALUATION)
        marked = set()
        for m in marks:
            _fields(m, ("criterionId", "tenths"))
            criterion = _id(m["criterionId"], "criterion id")
            if criterion not in criterion_ids:
                raise InvalidRequest("mark for unknown criterion " + criterion)
            if criterion in marked:
                raise InvalidRequest("criterion " + criterion + " marked twice in one evaluation")
            marked.add(criterion)
            _tenths(m["tenths"], "tenths")
    for p in assigned:
        _fields(p, ("judgeId", "teamId"))
        judges.add(_id(p["judgeId"], "judge id"))
        if _id(p["teamId"], "team id") not in team_ids:
            raise InvalidRequest("assigned pair names unknown team " + p["teamId"])
        if len(judges) > MAX_JUDGES:
            break
    if len(judges) > MAX_JUDGES:
        raise InvalidRequest("too many judges (at most %d)" % MAX_JUDGES)
    return request
