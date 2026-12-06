"""Statistics of the fairness analysis (design F12, ADR 0009), on cases worked by hand, a
published worked example, and seeded random cases (the seed is printed so a failure can be
replayed)."""

import math

import numpy as np
import pytest

from ferforge_fairness import stats


# ------------------------------------------------------------------ the additive model


def test_two_judges_two_teams_worked_by_hand():
    # j0 gives t0 8 and t1 6; j1 gives t0 6 and t1 4. j0 is 2 points more generous:
    # leniency +1 and -1 (they sum to 0), qualities 7 and 5.
    fit = stats.fit(teams=[0, 1, 0, 1], judges=[0, 0, 1, 1], y=[8, 6, 6, 4], n_teams=2, n_judges=2)
    assert fit is not None
    np.testing.assert_allclose(fit.leniency, [1.0, -1.0])
    np.testing.assert_allclose(fit.quality, [7.0, 5.0])


def test_a_harsh_judge_no_longer_sinks_the_teams_they_saw():
    # The case Gavel's author warns about: judge A (harsh) sees t0 and t1, judge B (generous)
    # sees t1 and t2. Through t1 the model sees B scores 4 higher: leniency A -2, B +2.
    # Qualities: t0 = 5 + 2 = 7, t1 = 3 + 2 = 5, t2 = 6 - 2 = 4. Raw means rank t2 first (6);
    # the model ranks t0 first.
    fit = stats.fit(teams=[0, 1, 1, 2], judges=[0, 0, 1, 1], y=[5, 3, 7, 6], n_teams=3, n_judges=2)
    np.testing.assert_allclose(fit.leniency, [-2.0, 2.0])
    np.testing.assert_allclose(fit.quality, [7.0, 5.0, 4.0])
    np.testing.assert_allclose(fit.residuals, [0, 0, 0, 0], atol=1e-9)


def test_a_disconnected_design_has_no_fit():
    assert stats.fit(teams=[0, 1], judges=[0, 1], y=[5, 6], n_teams=2, n_judges=2) is None
    assert stats.groups(teams=[0, 1], judges=[0, 1], n_teams=2, n_judges=2) == 2
    assert stats.groups(teams=[0, 1, 1], judges=[0, 1, 0], n_teams=2, n_judges=2) == 1


def test_groups_ignores_judges_and_teams_without_evaluations():
    # team 2 and judge 2 have no evaluation: they are not part of the design
    assert stats.groups(teams=[0, 1, 1], judges=[0, 0, 1], n_teams=3, n_judges=3) == 1


@pytest.mark.parametrize("seed", [11, 12, 13, 14, 15])
def test_the_fit_is_the_least_squares_solution(seed):
    print("seed", seed)
    rng = np.random.default_rng(seed)
    n_teams, n_judges = int(rng.integers(3, 12)), int(rng.integers(3, 9))
    pairs = [(t, j) for t in range(n_teams) for j in range(n_judges) if rng.random() < 0.6]
    pairs += [(t, t % n_judges) for t in range(n_teams)] + [(t, (t + 1) % n_judges) for t in range(n_teams)]
    pairs = sorted(set(pairs))
    teams = [p[0] for p in pairs]
    judges = [p[1] for p in pairs]
    y = rng.normal(50, 10, size=len(pairs))
    fit = stats.fit(teams, judges, y, n_teams, n_judges)
    # direct least squares on the design matrix, with the leniencies summing to 0 as one more row
    x = np.zeros((len(pairs) + 1, n_teams + n_judges))
    for row, (t, j) in enumerate(pairs):
        x[row, t] = 1
        x[row, n_teams + j] = 1
    x[-1, n_teams:] = 1
    target = np.append(y, 0.0)
    solution = np.linalg.lstsq(x, target, rcond=None)[0]
    np.testing.assert_allclose(fit.quality, solution[:n_teams], atol=1e-8)
    np.testing.assert_allclose(fit.leniency, solution[n_teams:], atol=1e-8)


# ------------------------------------------------------------------ Krippendorff's alpha

# The worked example of the Wikipedia article "Krippendorff's alpha" (section "A computational
# example"): 3 coders, 15 units, "*" for no value. The article gives alpha nominal = 0.691 and
# alpha interval = 0.811.
STAR = None
WIKIPEDIA = [
    [STAR, STAR, STAR, STAR, STAR, 3, 4, 1, 2, 1, 1, 3, 3, STAR, 3],
    [1, STAR, 2, 1, 3, 3, 4, 3, STAR, STAR, STAR, STAR, STAR, STAR, STAR],
    [STAR, STAR, 2, 1, 3, 4, 4, STAR, 2, 1, 1, 3, 3, STAR, 4],
]


def _units(coders):
    units = []
    for u in range(len(coders[0])):
        units.append([row[u] for row in coders if row[u] is not None])
    return units


def test_alpha_matches_the_published_worked_example():
    assert round(stats.krippendorff_alpha(_units(WIKIPEDIA), "interval"), 3) == 0.811
    assert round(stats.krippendorff_alpha(_units(WIKIPEDIA), "nominal"), 3) == 0.691


def test_alpha_of_perfect_agreement_is_one_and_undefined_cases_are_none():
    assert stats.krippendorff_alpha([[3, 3], [5, 5, 5], [1, 1]], "interval") == 1.0
    assert stats.krippendorff_alpha([[3, 3], [3, 3]], "interval") is None  # no variation at all
    assert stats.krippendorff_alpha([[3], [4]], "interval") is None  # no unit has two values
    assert stats.krippendorff_alpha([], "interval") is None


@pytest.mark.parametrize("seed", [21, 22, 23])
def test_alpha_agrees_with_the_krippendorff_library(seed):
    krippendorff = pytest.importorskip("krippendorff")
    print("seed", seed)
    rng = np.random.default_rng(seed)
    coders, units = 5, 12
    data = rng.integers(0, 30, size=(coders, units)).astype(float)
    data[rng.random(size=data.shape) < 0.3] = np.nan
    ours = stats.krippendorff_alpha(
        [[v for v in data[:, u] if not math.isnan(v)] for u in range(units)], "interval")
    theirs = krippendorff.alpha(reliability_data=data, level_of_measurement="interval")
    assert ours == pytest.approx(theirs, abs=1e-9)


# ------------------------------------------------------------------ ranks and the bootstrap


def test_ranks_put_the_highest_first_and_break_ties_by_id():
    assert stats.ranks([5.0, 7.0, 5.0], ["b", "a", "a2"]) == [3, 1, 2]


def test_the_bootstrap_is_the_same_for_the_same_seed_and_counts_skipped_resamples():
    # t1 is reviewed twice by j0 and once by j1: a resample of t1 that draws only j0's evaluations
    # cuts j1 off, so some resamples are skipped
    teams = [0, 0, 1, 1, 1]
    judges = [0, 1, 0, 0, 1]
    y = [8, 6, 5, 6, 4]
    a = stats.bootstrap(teams, judges, y, 2, 2, runs=200, seed=7)
    b = stats.bootstrap(teams, judges, y, 2, 2, runs=200, seed=7)
    assert a.used == b.used
    np.testing.assert_array_equal(a.quality, b.quality)
    assert 0 < a.used < 200
    assert a.quality.shape == (a.used, 2)
    assert a.leniency.shape == (a.used, 2)


def test_the_bootstrap_keeps_each_teams_number_of_evaluations():
    teams = [0, 0, 0, 1, 1, 2]
    judges = [0, 1, 2, 0, 1, 2]
    picks = stats.resample_within_teams(np.array(teams), np.random.default_rng(3))
    assert sorted(np.array(teams)[picks].tolist()) == sorted(teams)
