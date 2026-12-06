"""The statistics behind the fairness analysis (design F12, ADR 0009).

The additive model: each evaluation total is team quality plus judge leniency plus noise, fitted
by least squares on all evaluations together, with the leniencies summing to zero (so a team's
quality is what an average judge would give it). Leniency can only be estimated when judges and
teams form one connected group; otherwise there is no fit.

Everything here is plain arithmetic on numpy arrays; nothing changes a score.
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np


@dataclass(frozen=True)
class Fit:
    quality: np.ndarray    # one per team; nan for a team with no evaluation
    leniency: np.ndarray   # one per judge; nan for a judge with no evaluation
    residuals: np.ndarray  # one per evaluation


@dataclass(frozen=True)
class Bootstrap:
    used: int
    quality: np.ndarray    # (used, n_teams)
    leniency: np.ndarray   # (used, n_judges)


def _counts(teams, judges, n_teams, n_judges):
    counts = np.zeros((n_judges, n_teams))
    np.add.at(counts, (judges, teams), 1.0)
    return counts


def _groups_of(counts):
    """Connected groups of the bipartite graph judge-team, over judges and teams with evaluations."""
    linked = counts > 0
    judges_in = linked.any(axis=1)
    teams_in = linked.any(axis=0)
    left_j = judges_in.copy()
    groups = 0
    while left_j.any():
        groups += 1
        reach_j = np.zeros_like(left_j)
        reach_j[np.argmax(left_j)] = True
        while True:
            reach_t = linked[reach_j].any(axis=0)
            grown = linked[:, reach_t].any(axis=1) | reach_j
            if (grown == reach_j).all():
                break
            reach_j = grown
        left_j &= ~reach_j
    return groups + int((teams_in & ~linked[judges_in].any(axis=0)).sum()) if judges_in.any() else int(teams_in.sum())


def groups(teams, judges, n_teams: int, n_judges: int) -> int:
    """How many separate groups judges and teams form; 1 means the design is connected."""
    return _groups_of(_counts(np.asarray(teams), np.asarray(judges), n_teams, n_judges))


def _fit_counts(counts, teams, judges, y):
    n_judges, n_teams = counts.shape
    n_t = counts.sum(axis=0)
    n_j = counts.sum(axis=1)
    present_t = n_t > 0
    present_j = n_j > 0
    if _groups_of(counts) != 1:
        return None
    s_t = np.bincount(teams, weights=y, minlength=n_teams)
    s_j = np.bincount(judges, weights=y, minlength=n_judges)
    sub = counts[np.ix_(present_j, present_t)]
    inv_t = 1.0 / n_t[present_t]
    # Team qualities eliminated from the normal equations leave one system in the leniencies:
    # (diag(n_j) - N diag(1/n_t) N^T) l = s_j - N (s_t / n_t), plus the row sum(l) = 0.
    system = np.diag(n_j[present_j]) - (sub * inv_t) @ sub.T
    rhs = s_j[present_j] - sub @ (s_t[present_t] * inv_t)
    system = np.vstack([system, np.ones(system.shape[1])])
    rhs = np.append(rhs, 0.0)
    lenient = np.linalg.lstsq(system, rhs, rcond=None)[0]
    leniency = np.full(n_judges, np.nan)
    leniency[present_j] = lenient
    quality = np.full(n_teams, np.nan)
    quality[present_t] = (s_t[present_t] - sub.T @ lenient) * inv_t
    residuals = y - quality[teams] - leniency[judges]
    return Fit(quality, leniency, residuals)


def fit(teams, judges, y, n_teams: int, n_judges: int) -> Fit | None:
    """The least-squares fit of quality + leniency, or None when the design is not connected."""
    teams = np.asarray(teams, dtype=int)
    judges = np.asarray(judges, dtype=int)
    y = np.asarray(y, dtype=float)
    return _fit_counts(_counts(teams, judges, n_teams, n_judges), teams, judges, y)


def ranks(scores, ids) -> list[int]:
    """Rank 1 for the highest score; equal scores ordered by id, so the order is always the same."""
    order = sorted(range(len(scores)), key=lambda i: (-scores[i], ids[i]))
    result = [0] * len(scores)
    for position, i in enumerate(order, start=1):
        result[i] = position
    return result


def resample_within_teams(teams: np.ndarray, rng: np.random.Generator) -> np.ndarray:
    """Indices of a resample: each team's evaluations drawn again with replacement, same count per team."""
    order = np.argsort(teams, kind="stable")
    sorted_teams = teams[order]
    starts = np.searchsorted(sorted_teams, sorted_teams, side="left")
    ends = np.searchsorted(sorted_teams, sorted_teams, side="right")
    draws = starts + np.floor(rng.random(len(teams)) * (ends - starts)).astype(int)
    return order[draws]


def bootstrap(teams, judges, y, n_teams: int, n_judges: int, runs: int, seed: int) -> Bootstrap:
    """Fits the model again on resamples. A resample that loses a judge or a team of the design,
    or is no longer connected, is skipped (and counted by what is left in ``used``)."""
    teams = np.asarray(teams, dtype=int)
    judges = np.asarray(judges, dtype=int)
    y = np.asarray(y, dtype=float)
    present_j = np.bincount(judges, minlength=n_judges) > 0
    present_t = np.bincount(teams, minlength=n_teams) > 0
    rng = np.random.default_rng(seed)
    qualities, leniencies = [], []
    for _ in range(runs):
        pick = resample_within_teams(teams, rng)
        t, j, v = teams[pick], judges[pick], y[pick]
        counts = _counts(t, j, n_teams, n_judges)
        if not ((counts.sum(axis=1) > 0) == present_j).all():
            continue
        result = _fit_counts(counts, t, j, v)
        if result is None:
            continue
        qualities.append(result.quality)
        leniencies.append(result.leniency)
    used = len(qualities)
    return Bootstrap(used,
                     np.array(qualities).reshape(used, n_teams),
                     np.array(leniencies).reshape(used, n_judges))


def raw_bootstrap(teams, y, n_teams: int, runs: int, seed: int) -> np.ndarray:
    """Team means on resamples, for when there is no model fit: (runs, n_teams)."""
    teams = np.asarray(teams, dtype=int)
    y = np.asarray(y, dtype=float)
    n_t = np.bincount(teams, minlength=n_teams).astype(float)
    rng = np.random.default_rng(seed)
    means = np.full((runs, n_teams), np.nan)
    with np.errstate(invalid="ignore", divide="ignore"):
        for r in range(runs):
            pick = resample_within_teams(teams, rng)
            means[r] = np.bincount(teams[pick], weights=y[pick], minlength=n_teams) / n_t
    return means


def krippendorff_alpha(units, metric: str = "interval") -> float | None:
    """Krippendorff's alpha over units (here: teams), each a list of the values coders gave it
    (here: one judge's mark each). Units with fewer than two values carry no information on
    agreement and are left out. None when alpha is undefined (fewer than two pairable values,
    or no variation at all)."""
    pairable = [np.asarray(u, dtype=float) for u in units if len(u) >= 2]
    if not pairable:
        return None
    values = np.concatenate(pairable)
    n = len(values)
    if metric == "interval":
        def disagreement(v):  # sum over ordered pairs i != j of (v_i - v_j)^2
            return 2.0 * (len(v) * np.sum(v * v) - np.sum(v) ** 2)
    elif metric == "nominal":
        def disagreement(v):  # ordered pairs with different values
            _, counts = np.unique(v, return_counts=True)
            return float(len(v) ** 2 - np.sum(counts ** 2))
    else:
        raise ValueError("unknown metric " + metric)
    observed = sum(disagreement(u) / (len(u) - 1) for u in pairable)
    expected = disagreement(values) / (n - 1)
    if expected == 0:
        return None
    return float(1.0 - observed / expected)
