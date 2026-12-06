"""The fairness report (design F12, F13; threat model T56, T58; failure rows 4m). It only reads
scores and raises flags: nothing in it changes a score or a ranking."""

import copy
import json

import numpy as np
import pytest

from ferforge_fairness import analysis, stats


def ev(judge, team, total, gap=-1, marks=None):
    return {"judgeId": judge, "teamId": team, "totalTenths": float(total),
            "marks": marks if marks is not None else [{"criterionId": "c1", "tenths": float(total)}],
            "gapMillis": gap}


def req(evaluations, teams, assigned=(), runs=200, seed=1, extra=None, criteria=None):
    return {
        "roundId": "R1",
        "criteria": criteria or [{"id": "c1", "maxTenths": 100.0}],
        "teams": [{"id": t, "extraTenths": float((extra or {}).get(t, 0))} for t in teams],
        "evaluations": evaluations,
        "assigned": [{"judgeId": j, "teamId": t} for j, t in assigned],
        "bootstrapRuns": runs,
        "seed": seed,
    }


def team(report, team_id):
    return next(t for t in report["teams"] if t["teamId"] == team_id)


def judge(report, judge_id):
    return next(j for j in report["judges"] if j["judgeId"] == judge_id)


def flags(report, code):
    return [f["subject"] for f in report["flags"] if f["code"] == code]


# ------------------------------------------------------------------ the worked case

# Judge A (harsh) sees t0 and t1, judge B (generous) sees t1 and t2 (tenths of a point).
GAVEL = [ev("A", "t0", 50), ev("A", "t1", 30), ev("B", "t1", 70), ev("B", "t2", 60)]


def test_the_worked_case_gives_both_rankings_and_flags_the_difference():
    report = analysis.analyse(req(GAVEL, ["t0", "t1", "t2"], assigned=[("A", "t2")], runs=0))
    # raw: t2 60, then t0 and t1 at 50 (equal: ordered by id)
    assert [team(report, t)["rawMean"] for t in ("t0", "t1", "t2")] == [50.0, 50.0, 60.0]
    assert [team(report, t)["rawRank"] for t in ("t0", "t1", "t2")] == [2, 3, 1]
    # model: A is 20 tenths below an average judge, B 20 above; t0 70, t1 50, t2 40
    assert report["connected"] and report["groups"] == 1
    assert [team(report, t)["adjusted"] for t in ("t0", "t1", "t2")] == [70.0, 50.0, 40.0]
    assert [team(report, t)["adjustedRank"] for t in ("t0", "t1", "t2")] == [1, 2, 3]
    assert (judge(report, "A")["leniency"], judge(report, "B")["leniency"]) == (-20.0, 20.0)
    assert flags(report, "rankings-differ") == ["t0"]
    assert sorted(flags(report, "few-evaluations")) == ["t0", "t2"]
    assert report["missingCount"] == 1
    assert report["missing"] == [{"judgeId": "A", "teamId": "t2"}]
    assert flags(report, "missing-evaluations") == [""]
    # with no resamples, a rank range is the rank itself
    assert report["resamplesUsed"] == 0
    assert (team(report, "t0")["rankLow"], team(report, "t0")["rankHigh"]) == (1, 1)


def test_the_systems_points_count_in_both_rankings():
    report = analysis.analyse(req(GAVEL, ["t0", "t1", "t2"], extra={"t1": 30}, runs=0))
    assert team(report, "t1")["rawMean"] == 80.0
    assert team(report, "t1")["adjusted"] == 80.0
    assert team(report, "t1")["adjustedRank"] == 1


def test_leaving_a_judge_out_who_was_the_only_one_to_see_a_team_gives_no_winner():
    report = analysis.analyse(req(GAVEL, ["t0", "t1", "t2"], runs=0))
    assert judge(report, "A")["winnerWithout"] == ""
    assert flags(report, "judge-decides-winner") == []


def test_a_team_without_evaluations_is_flagged_and_not_ranked():
    report = analysis.analyse(req(GAVEL, ["t0", "t1", "t2", "t3"], runs=0))
    t3 = team(report, "t3")
    assert (t3["evaluations"], t3["rawKnown"], t3["adjustedKnown"], t3["rawRank"], t3["adjustedRank"]) == (0, False, False, 0, 0)
    assert flags(report, "no-evaluations") == ["t3"]


# ------------------------------------------------------------------ connected or not (T58)


def test_a_disconnected_design_gives_raw_scores_only():
    evaluations = [ev("A", "t0", 50), ev("A", "t1", 30), ev("B", "t2", 70), ev("B", "t3", 60)]
    report = analysis.analyse(req(evaluations, ["t0", "t1", "t2", "t3"], runs=50))
    assert not report["connected"] and report["groups"] == 2
    assert all(not t["adjustedKnown"] for t in report["teams"])
    assert all(not j["leniencyKnown"] for j in report["judges"])
    assert report["rangesFor"] == "raw"
    assert flags(report, "design-not-connected") == [""]
    assert flags(report, "rankings-differ") == []
    assert team(report, "t2")["rawRank"] == 1


# ------------------------------------------------------------------ a judge gaming the model (T56)


def crossed_design(seed, gamer=None, judges=6):
    rng = np.random.default_rng(seed)
    quality = {"t%d" % i: 700 - 20 * i for i in range(6)}
    evaluations = []
    for j in range(judges):
        lenient = rng.normal(0, 15)
        for t, q in quality.items():
            total = q + lenient + rng.normal(0, 10)
            if gamer is not None and j == gamer:
                total = 1000 if t == "t3" else 0
            evaluations.append(ev("j%d" % j, t, round(min(1000, max(0, total)))))
    return evaluations, list(quality)


@pytest.mark.parametrize("seed", [31, 32, 33])
def test_a_judge_who_games_the_model_is_flagged_and_changes_nothing(seed):
    print("seed", seed)
    evaluations, teams = crossed_design(seed, gamer=5)
    given = copy.deepcopy(evaluations)
    report = analysis.analyse(req(evaluations, teams, runs=100, seed=seed))
    assert evaluations == given, "the analysis never changes its input"
    assert "j5" in flags(report, "judge-decides-winner")
    assert flags(report, "judge-out-of-line") == ["j5"]
    for t in teams:  # the raw means are the plain averages of what judges sent
        sent = [e["totalTenths"] for e in evaluations if e["teamId"] == t]
        assert team(report, t)["rawMean"] == pytest.approx(sum(sent) / len(sent), abs=1e-4)


@pytest.mark.parametrize("seed", [41, 42])
def test_honest_judges_are_not_flagged(seed):
    evaluations, teams = crossed_design(seed)
    report = analysis.analyse(req(evaluations, teams, runs=100, seed=seed))
    assert flags(report, "judge-out-of-line") == []
    assert flags(report, "judge-decides-winner") == []


# ------------------------------------------------------------------ ranges, ties, stability


def test_clear_gaps_give_certain_ranks_and_close_scores_give_ties():
    clear, teams = crossed_design(51)
    report = analysis.analyse(req(clear, teams, runs=200, seed=51))
    # a resample that draws none of a judge's evaluations is skipped (about 1 in 100 here)
    assert 190 <= report["resamplesUsed"] <= 200
    assert report["rangesFor"] == "adjusted"
    for t in report["teams"]:
        assert t["rankLow"] <= t["adjustedRank"] <= t["rankHigh"]
    winner = next(t for t in report["teams"] if t["adjustedRank"] == 1)
    assert (winner["teamId"], winner["rankLow"], winner["rankHigh"]) == ("t0", 1, 1)
    assert winner["keepsRankShare"] >= 0.95
    assert flags(report, "winner-uncertain") == []

    rng = np.random.default_rng(52)
    close = [ev("j%d" % j, "t%d" % i, round(500 + rng.normal(0, 60))) for j in range(4) for i in range(5)]
    report = analysis.analyse(req(close, ["t%d" % i for i in range(5)], runs=200, seed=52))
    assert flags(report, "winner-uncertain") != []
    assert any(len(group) > 1 for group in report["ties"])


def test_the_same_scores_give_the_same_report():
    evaluations, teams = crossed_design(61)
    a = analysis.analyse(req(evaluations, teams, runs=100, seed=9))
    b = analysis.analyse(req(copy.deepcopy(evaluations), teams, runs=100, seed=9))
    assert json.dumps(a, sort_keys=True, allow_nan=False) == json.dumps(b, sort_keys=True, allow_nan=False)
    assert a["seed"] == 9 and a["bootstrapRuns"] == 100
    assert a["software"].startswith("ferforge-fairness 1; numpy ")


def test_leniency_has_an_error_bar_around_it():
    evaluations, teams = crossed_design(71)
    report = analysis.analyse(req(evaluations, teams, runs=200, seed=71))
    for j in report["judges"]:
        assert j["leniencyKnown"]
        assert j["leniencyLow"] <= j["leniency"] <= j["leniencyHigh"]
    assert sum(j["leniency"] for j in report["judges"]) == pytest.approx(0, abs=1e-3)


# ------------------------------------------------------------------ analytics (F13)


def test_spread_and_agreement_per_criterion():
    criteria = [{"id": "c1", "maxTenths": 50.0}, {"id": "c2", "maxTenths": 50.0}]
    # c1: judges agree exactly; c2: judges contradict each other
    evaluations = [
        ev("A", "t0", 70, marks=[{"criterionId": "c1", "tenths": 40.0}, {"criterionId": "c2", "tenths": 30.0}]),
        ev("B", "t0", 50, marks=[{"criterionId": "c1", "tenths": 40.0}, {"criterionId": "c2", "tenths": 10.0}]),
        ev("A", "t1", 30, marks=[{"criterionId": "c1", "tenths": 20.0}, {"criterionId": "c2", "tenths": 10.0}]),
        ev("B", "t1", 50, marks=[{"criterionId": "c1", "tenths": 20.0}, {"criterionId": "c2", "tenths": 30.0}]),
    ]
    report = analysis.analyse(req(evaluations, ["t0", "t1"], runs=0, criteria=criteria))
    c1 = next(c for c in report["criteria"] if c["criterionId"] == "c1")
    c2 = next(c for c in report["criteria"] if c["criterionId"] == "c2")
    assert (c1["marks"], c1["mean"], c1["minimum"], c1["maximum"]) == (4, 30.0, 20.0, 40.0)
    assert c1["sd"] == pytest.approx(11.547, abs=1e-3)  # sample standard deviation of 40, 40, 20, 20
    assert (c1["alphaKnown"], c1["alpha"]) == (True, 1.0)
    expected = stats.krippendorff_alpha([[30, 10], [10, 30]], "interval")
    assert c2["alpha"] == pytest.approx(expected, abs=1e-4) and c2["alpha"] < 0.667
    assert flags(report, "low-agreement") == ["c2"]


def test_agreement_is_unknown_when_no_team_has_two_marks():
    report = analysis.analyse(req([ev("A", "t0", 50), ev("A", "t1", 40)], ["t0", "t1"], runs=0))
    c1 = report["criteria"][0]
    assert (c1["alphaKnown"], c1["alpha"]) == (False, 0.0)


def test_time_between_evaluations_by_judge_and_overall():
    evaluations = [ev("A", "t0", 50, gap=-1), ev("A", "t1", 50, gap=60_000), ev("A", "t2", 50, gap=120_000),
                   ev("B", "t0", 50, gap=-1), ev("B", "t1", 50, gap=30_000)]
    report = analysis.analyse(req(evaluations, ["t0", "t1", "t2"], runs=0))
    assert (judge(report, "A")["timedEvaluations"], judge(report, "A")["medianGapMillis"]) == (2, 90_000)
    assert (judge(report, "B")["timedEvaluations"], judge(report, "B")["medianGapMillis"]) == (1, 30_000)
    assert report["medianGapMillis"] == 60_000


def test_the_missing_list_is_capped_but_the_count_is_not():
    evaluations = [ev("j0", "t0", 50), ev("j1", "t0", 40)]
    assigned = [("j%d" % i, t) for i in range(300) for t in ("t0", "t1")]
    report = analysis.analyse(req(evaluations, ["t0", "t1"], assigned=assigned, runs=0))
    assert report["missingCount"] == 598
    assert len(report["missing"]) == 500
