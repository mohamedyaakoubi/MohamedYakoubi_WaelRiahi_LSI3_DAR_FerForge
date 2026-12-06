"""The CORBA servant (design F12, F13; threat model T53, T54; failure rows of section 4m).

The servant runs in its own process (fake_service.py, with a stand-in for the analysis) and these
tests call it as the Java bridge does: through a real omniORBpy object reference over IIOP, at
corbaloc::127.0.0.1:<port>/FerForgeFairness.
"""

import json
import os
import socket
import subprocess
import sys
import threading
import time

import pytest

from omniORB import CORBA

import FerForge

HERE = os.path.dirname(os.path.abspath(__file__))


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


@pytest.fixture(scope="module")
def service():
    port = free_port()
    proc = subprocess.Popen(
        [sys.executable, os.path.join(HERE, "fake_service.py"), str(port)],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
    )
    try:
        ready = {}

        def read_ready():
            ready["line"] = proc.stdout.readline()

        reader = threading.Thread(target=read_ready, daemon=True)
        reader.start()
        reader.join(30)
        assert ready.get("line"), "the service printed no ready line: " + _stderr_after_exit(proc)
        assert ready["line"].strip() == "Fer forge fairness service ready on port %d" % port

        orb = CORBA.ORB_init(["client"], CORBA.ORB_ID)
        obj = orb.string_to_object("corbaloc::127.0.0.1:%d/FerForgeFairness" % port)
        yield obj._narrow(FerForge.FairnessService), proc, port
    finally:
        proc.terminate()
        try:
            proc.wait(10)
        except subprocess.TimeoutExpired:
            proc.kill()


def _stderr_after_exit(proc):
    proc.kill()
    return proc.stderr.read()[-2000:]


def make_request(round_id="r1"):
    return FerForge.AnalysisRequest(
        roundId=round_id,
        criteria=[FerForge.CriterionInfo("c1", 30.0), FerForge.CriterionInfo("c2", 0.5)],
        teams=[FerForge.TeamInfo("t1", 10.0), FerForge.TeamInfo("t2", 0.0)],
        evaluations=[
            FerForge.Evaluation(
                judgeId="j1", teamId="t1", totalTenths=57.5,
                marks=[FerForge.Mark("c1", 27.5), FerForge.Mark("c2", 0.1)],
                gapMillis=-1),
            FerForge.Evaluation(
                judgeId="j1", teamId="t2", totalTenths=40.0, marks=[],
                gapMillis=2 ** 40 + 3),
        ],
        assigned=[FerForge.Pair("j2", "t1"), FerForge.Pair("j2", "t2")],
        bootstrapRuns=500,
        seed=2 ** 62 + 1,
    )


EXPECTED_DICT = {
    "roundId": "r1",
    "criteria": [{"id": "c1", "maxTenths": 30.0}, {"id": "c2", "maxTenths": 0.5}],
    "teams": [{"id": "t1", "extraTenths": 10.0}, {"id": "t2", "extraTenths": 0.0}],
    "evaluations": [
        {"judgeId": "j1", "teamId": "t1", "totalTenths": 57.5,
         "marks": [{"criterionId": "c1", "tenths": 27.5}, {"criterionId": "c2", "tenths": 0.1}],
         "gapMillis": -1},
        {"judgeId": "j1", "teamId": "t2", "totalTenths": 40.0, "marks": [],
         "gapMillis": 2 ** 40 + 3},
    ],
    "assigned": [{"judgeId": "j2", "teamId": "t1"}, {"judgeId": "j2", "teamId": "t2"}],
    "bootstrapRuns": 500,
    "seed": 2 ** 62 + 1,
}


def test_full_round_trip_every_field_type(service):
    svc, _, _ = service
    report = svc.analyse(make_request())

    # The request arrived as the plain dict the analysis expects (the stand-in echoes it).
    assert len(report.flags) == 1
    assert json.loads(report.flags[0].message) == EXPECTED_DICT

    # The report dict came back as the right structs.
    assert isinstance(report, FerForge.AnalysisReport)
    assert (report.roundId, report.software, report.seed) == ("r1", "fake 1", 2 ** 62 + 1)
    assert (report.bootstrapRuns, report.resamplesUsed, report.groups) == (500, 7, 1)
    assert report.connected is True
    assert report.rangesFor == "adjusted"
    team = report.teams[0]
    assert isinstance(team, FerForge.TeamResult)
    assert (team.teamId, team.evaluations, team.rawKnown, team.rawMean, team.rawRank) == (
        "t1", 3, True, 71.5, 1)
    assert (team.adjustedKnown, team.adjusted, team.adjustedRank) == (False, 0.0, 0)
    assert (team.rankLow, team.rankHigh, team.keepsRankShare) == (1, 2, 0.875)
    judge = report.judges[0]
    assert isinstance(judge, FerForge.JudgeResult)
    assert (judge.judgeId, judge.leniencyKnown, judge.leniency) == ("j1", True, -1.25)
    assert (judge.leniencyLow, judge.leniencyHigh, judge.residualRms) == (-2.5, 0.125, 0.5)
    assert (judge.winnerWithout, judge.maxRankShiftWithout) == ("t1", 2)
    assert (judge.timedEvaluations, judge.medianGapMillis) == (2, 2 ** 40)
    crit = report.criteria[0]
    assert isinstance(crit, FerForge.CriterionResult)
    assert (crit.criterionId, crit.marks, crit.mean, crit.sd) == ("c1", 9, 6.5, 1.5)
    assert (crit.minimum, crit.maximum, crit.alphaKnown, crit.alpha) == (2.0, 10.0, True, 0.75)
    assert report.missingCount == 2
    assert [(p.judgeId, p.teamId) for p in report.missing] == [("j2", "t1"), ("j2", "t2")]
    assert [list(group) for group in report.ties] == [["t1", "t2"], ["t3"], []]
    assert report.medianGapMillis == -1


def test_empty_sequences_round_trip(service):
    svc, _, _ = service
    request = FerForge.AnalysisRequest("r1", [], [], [], [], 0, 0)
    report = svc.analyse(request)
    assert json.loads(report.flags[0].message) == {
        "roundId": "r1", "criteria": [], "teams": [], "evaluations": [], "assigned": [],
        "bootstrapRuns": 0, "seed": 0}
    assert report.missingCount == 0 and list(report.missing) == []


def test_invalid_request_keeps_its_reason(service):
    svc, _, _ = service
    with pytest.raises(FerForge.InvalidRequest) as caught:
        svc.analyse(make_request("invalid"))
    assert caught.value.reason == "too many teams"


def test_unexpected_error_hides_its_text(service):
    svc, proc, _ = service
    with pytest.raises(FerForge.InvalidRequest) as caught:
        svc.analyse(make_request("boom"))
    assert caught.value.reason == "analysis failed"
    assert "12345" not in caught.value.reason and "secret" not in caught.value.reason
    # The service is still up afterwards, and its log names the class only, never the text.
    assert svc.analyse(make_request()).roundId == "r1"
    assert proc.poll() is None


def test_second_call_while_one_runs_is_busy(service):
    svc, _, _ = service
    outcome = {}

    def slow():
        outcome["report"] = svc.analyse(make_request("slow"))

    worker = threading.Thread(target=slow)
    worker.start()
    time.sleep(0.7)
    with pytest.raises(FerForge.InvalidRequest) as caught:
        svc.analyse(make_request())
    assert caught.value.reason == "busy"
    worker.join(15)
    assert outcome["report"].roundId == "slow"
    # The lock is released afterwards.
    assert svc.analyse(make_request()).roundId == "r1"


def test_version(service):
    svc, _, _ = service
    text = svc.version()
    assert text.startswith("ferforge-fairness ") and "numpy" in text and len(text) < 80


def test_service_log_has_no_request_data(service):
    svc, proc, _ = service
    # A fresh process is used so the log can be read without blocking on a running one.
    port = free_port()
    other = subprocess.Popen(
        [sys.executable, os.path.join(HERE, "fake_service.py"), str(port)],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    try:
        other.stdout.readline()
        orb = CORBA.ORB_init(["client"], CORBA.ORB_ID)
        obj = orb.string_to_object("corbaloc::127.0.0.1:%d/FerForgeFairness" % port)
        client = obj._narrow(FerForge.FairnessService)
        with pytest.raises(FerForge.InvalidRequest):
            client.analyse(make_request("boom"))
    finally:
        other.terminate()
        other.wait(10)
    log = other.stderr.read()
    assert "RuntimeError" in log
    assert "12345" not in log and "secret" not in log and "t1" not in log


# ------------------------------------------------------------------ the conversion, without a network


@pytest.fixture
def corba_server(monkeypatch):
    """The module, imported with stand-ins for analysis and limits when the real ones are not
    there yet (they are written separately), and removed again afterwards."""
    import importlib
    import types

    try:
        importlib.import_module("ferforge_fairness.analysis")
        importlib.import_module("ferforge_fairness.limits")
    except ImportError:
        limits = types.ModuleType("ferforge_fairness.limits")
        limits.InvalidRequest = type("InvalidRequest", (Exception,), {})
        analysis = types.ModuleType("ferforge_fairness.analysis")
        analysis.analyse = lambda request: {}
        for name, module in (("limits", limits), ("analysis", analysis)):
            monkeypatch.setitem(sys.modules, "ferforge_fairness." + name, module)
            monkeypatch.setattr("ferforge_fairness." + name, module, raising=False)
    monkeypatch.delitem(sys.modules, "ferforge_fairness.corba_server", raising=False)
    module = importlib.import_module("ferforge_fairness.corba_server")
    yield module
    sys.modules.pop("ferforge_fairness.corba_server", None)


def test_struct_to_dict_and_back(corba_server):
    request = make_request()
    as_dict = corba_server.to_plain(request)
    assert as_dict == EXPECTED_DICT
    again = corba_server.to_struct(FerForge.AnalysisRequest, as_dict)
    assert isinstance(again, FerForge.AnalysisRequest)
    assert isinstance(again.evaluations[0].marks[0], FerForge.Mark)
    assert corba_server.to_plain(again) == EXPECTED_DICT


@pytest.mark.parametrize("change", [
    lambda d: d.pop("seed"),                                   # a missing field
    lambda d: d.update(extra=1),                               # a field the contract does not have
    lambda d: d.update(bootstrapRuns="500"),                   # text where a number goes
    lambda d: d.update(bootstrapRuns=True),                    # a boolean is not a number
    lambda d: d.update(bootstrapRuns=2 ** 31),                 # outside a 32-bit long
    lambda d: d.update(roundId=5),                             # a number where text goes
    lambda d: d["teams"][0].update(extraTenths="1"),
    lambda d: d.update(teams={"id": "t1"}),                    # a map where a list goes
])
def test_a_report_that_does_not_fit_the_contract_is_refused(corba_server, change):
    bad = json.loads(json.dumps(EXPECTED_DICT))
    change(bad)
    with pytest.raises((ValueError, TypeError, KeyError)):
        corba_server.to_struct(FerForge.AnalysisRequest, bad)
