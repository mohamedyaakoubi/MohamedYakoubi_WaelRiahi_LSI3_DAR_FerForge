"""Input limits of the analysis (threat model T53, T54; ASVS v5.0.0-2.2.1, 15.2.2, 15.3.5):
every field is checked, every cap is tested at its value and one above, before any work."""

import copy

import pytest

from ferforge_fairness import limits
from ferforge_fairness.limits import InvalidRequest


def evaluation(judge, team, total=50.0, gap=-1):
    return {"judgeId": judge, "teamId": team, "totalTenths": total,
            "marks": [{"criterionId": "c1", "tenths": total}], "gapMillis": gap}


def request(**changes):
    base = {
        "roundId": "R1",
        "criteria": [{"id": "c1", "maxTenths": 100.0}],
        "teams": [{"id": "t1", "extraTenths": 0.0}, {"id": "t2", "extraTenths": 10.0}],
        "evaluations": [evaluation("j1", "t1"), evaluation("j1", "t2")],
        "assigned": [{"judgeId": "j1", "teamId": "t1"}],
        "bootstrapRuns": 100,
        "seed": 7,
    }
    base.update(changes)
    return base


def refused(req):
    with pytest.raises(InvalidRequest) as e:
        limits.check(req)
    return str(e.value)


def test_a_sound_request_passes_unchanged():
    req = request()
    assert limits.check(copy.deepcopy(req)) == req


def test_caps_hold_at_their_value_and_refuse_one_more():
    many_teams = [{"id": "t%d" % i, "extraTenths": 0.0} for i in range(limits.MAX_TEAMS)]
    limits.check(request(teams=many_teams))
    assert refused(request(teams=many_teams + [{"id": "tx", "extraTenths": 0.0}])) == "too many teams (at most 200)"

    many_criteria = [{"id": "c%d" % i, "maxTenths": 10.0} for i in range(limits.MAX_CRITERIA)]
    limits.check(request(criteria=many_criteria, evaluations=[]))
    assert refused(request(criteria=many_criteria + [{"id": "cx", "maxTenths": 1.0}], evaluations=[])) \
        == "too many criteria (at most 64)"

    assert limits.check(request(bootstrapRuns=limits.MAX_BOOTSTRAP_RUNS))["bootstrapRuns"] == 1000
    assert refused(request(bootstrapRuns=limits.MAX_BOOTSTRAP_RUNS + 1)) == "bootstrapRuns must be a whole number from 0 to 1000"
    assert refused(request(bootstrapRuns=-1)) == "bootstrapRuns must be a whole number from 0 to 1000"


def test_too_many_evaluations_or_judges_are_refused_before_any_work():
    teams = [{"id": "t%d" % i, "extraTenths": 0.0} for i in range(200)]
    at_cap = [evaluation("j%d" % (i // 200), "t%d" % (i % 200)) for i in range(limits.MAX_EVALUATIONS)]
    limits.check(request(teams=teams, evaluations=at_cap, assigned=[]))
    over = at_cap + [evaluation("j100", "t0")]
    assert refused(request(teams=teams, evaluations=over, assigned=[])) == "too many evaluations (at most 20000)"
    judges = [evaluation("j%d" % i, "t1") for i in range(limits.MAX_JUDGES + 1)]
    assert refused(request(evaluations=judges, assigned=[])) == "too many judges (at most 300)"


def test_too_many_marks_or_assigned_pairs_are_refused():
    marks = [{"criterionId": "c1", "tenths": 1.0}] * (limits.MAX_MARKS_PER_EVALUATION + 1)
    e = evaluation("j1", "t1")
    e["marks"] = marks
    assert refused(request(evaluations=[e])) == "too many marks in one evaluation (at most 64)"
    pairs = [{"judgeId": "j%d" % i, "teamId": "t1"} for i in range(limits.MAX_ASSIGNED + 1)]
    assert refused(request(assigned=pairs)) == "too many assigned pairs (at most 60000)"


@pytest.mark.parametrize("field, value", [
    ("bootstrapRuns", True), ("bootstrapRuns", "100"), ("bootstrapRuns", 10.5),
    ("seed", -1), ("seed", 2 ** 63), ("seed", 1.0), ("roundId", 5), ("roundId", "R 1"), ("roundId", ""),
])
def test_wrong_types_and_shapes_are_refused(field, value):
    assert refused(request(**{field: value})).startswith(field)


@pytest.mark.parametrize("bad", [float("nan"), float("inf"), -1.0, 1e7, True, "5"])
def test_numbers_must_be_finite_and_in_range(bad):
    e = evaluation("j1", "t1")
    e["totalTenths"] = bad
    assert refused(request(evaluations=[e])) == "totalTenths must be a number from 0 to 1000000"


def test_unknown_or_missing_fields_are_refused():
    req = request()
    req["extra"] = 1
    assert refused(req) == "unexpected field extra"
    req = request()
    del req["seed"]
    assert refused(req) == "missing field seed"
    e = evaluation("j1", "t1")
    e["note"] = "x"
    assert refused(request(evaluations=[e])) == "unexpected field note"


def test_evaluations_must_name_known_teams_and_criteria_once_per_judge_and_team():
    assert refused(request(evaluations=[evaluation("j1", "t9")])) == "evaluation of unknown team t9"
    e = evaluation("j1", "t1")
    e["marks"] = [{"criterionId": "c9", "tenths": 1.0}]
    assert refused(request(evaluations=[e])) == "mark for unknown criterion c9"
    e["marks"] = [{"criterionId": "c1", "tenths": 1.0}, {"criterionId": "c1", "tenths": 2.0}]
    assert refused(request(evaluations=[e])) == "criterion c1 marked twice in one evaluation"
    assert refused(request(evaluations=[evaluation("j1", "t1"), evaluation("j1", "t1")])) \
        == "j1 evaluated t1 twice"
    assert refused(request(assigned=[{"judgeId": "j1", "teamId": "t9"}])) == "assigned pair names unknown team t9"
    assert refused(request(teams=[{"id": "t1", "extraTenths": 0.0}, {"id": "t1", "extraTenths": 0.0}],
                           evaluations=[])) == "team t1 listed twice"
    assert refused(request(teams=[])) == "teams must list 1 to 200 items"
    assert refused(request(criteria=[])) == "criteria must list 1 to 64 items"


def test_gaps_are_whole_milliseconds_or_minus_one():
    assert refused(request(evaluations=[evaluation("j1", "t1", gap=-2)])) \
        == "gapMillis must be a whole number from -1 to 604800000"
    limits.check(request(evaluations=[evaluation("j1", "t1", gap=604_800_000)]))


def test_the_largest_seed_and_number_of_judges_are_accepted():
    limits.check(request(seed=2 ** 63 - 1))
    limits.check(request(evaluations=[evaluation("j%d" % i, "t1") for i in range(limits.MAX_JUDGES)], assigned=[]))
    assert refused(request(criteria=[{"id": "c1", "maxTenths": 1.0}] * 2)) == "criterion c1 listed twice"
