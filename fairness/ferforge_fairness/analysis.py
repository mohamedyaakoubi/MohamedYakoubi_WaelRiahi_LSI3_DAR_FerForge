"""The fairness report of one round (design F12, F13, section 13; ADR 0009).

It reads the scores and raises flags; it never changes a score or a ranking (constraint of F12).
The organizer reads it and chooses which ranking counts. The report is the same for the same
request: the bootstrap draws from a generator seeded with the request's seed, and every number is
rounded to 4 decimals, so its fingerprint can be recomputed by anyone (threat model T57).

Field names follow the IDL contract (idl/FerForge.idl), so the CORBA servant can copy them over.
"""

from __future__ import annotations

import math

import numpy as np

from ferforge_fairness import limits, stats

SOFTWARE = "ferforge-fairness 1; numpy " + np.__version__
MISSING_LISTED = 500
OUT_OF_LINE = 2.5          # a judge's residual spread this many times the median judge's
MIN_FOR_OUT_OF_LINE = 3    # evaluations a judge needs before their spread is compared
ALPHA_RELIABLE = 0.800     # Krippendorff's thresholds: rely on data at or above .800,
ALPHA_TENTATIVE = 0.667    # draw tentative conclusions between .667 and .800, below discard


def _r(x: float) -> float:
    return float(round(float(x), 4))


def _java_round(x: float) -> int:
    """What the score server's ranking does with an average (Math.round): halves go up."""
    return math.floor(x + 0.5)


def _ranks(scores: np.ndarray, ids: list[str], known: np.ndarray) -> list[int]:
    """Rank 1 for the highest known score, ties by id; 0 for a team with no score."""
    order = sorted((i for i in range(len(ids)) if known[i]), key=lambda i: (-scores[i], ids[i]))
    result = [0] * len(ids)
    for position, i in enumerate(order, start=1):
        result[i] = position
    return result


def _winner(scores: np.ndarray, ids: list[str], known: np.ndarray) -> str:
    ranked = _ranks(scores, ids, known)
    return ids[ranked.index(1)] if 1 in ranked else ""


def _flag(code: str, subject: str, message: str) -> dict:
    return {"code": code, "subject": subject, "message": message}


def analyse(request: dict) -> dict:
    limits.check(request)
    team_ids = [t["id"] for t in request["teams"]]
    team_index = {t: i for i, t in enumerate(team_ids)}
    extra = np.array([float(t["extraTenths"]) for t in request["teams"]])
    evaluations = request["evaluations"]
    judge_ids = sorted({e["judgeId"] for e in evaluations} | {p["judgeId"] for p in request["assigned"]})
    judge_index = {j: i for i, j in enumerate(judge_ids)}
    n_teams, n_judges = len(team_ids), len(judge_ids)
    t = np.array([team_index[e["teamId"]] for e in evaluations], dtype=int)
    j = np.array([judge_index[e["judgeId"]] for e in evaluations], dtype=int)
    y = np.array([float(e["totalTenths"]) for e in evaluations])
    runs, seed = request["bootstrapRuns"], request["seed"]
    flags: list[dict] = []

    n_t = np.bincount(t, minlength=n_teams)
    n_j = np.bincount(j, minlength=n_judges)
    known = n_t > 0
    with np.errstate(invalid="ignore", divide="ignore"):
        mean = np.bincount(t, weights=y, minlength=n_teams) / n_t
    raw = mean + extra
    raw_published = np.array([_java_round(m) if k else 0 for m, k in zip(mean, known)]) + extra
    raw_rank = _ranks(raw_published, team_ids, known)

    groups = stats.groups(t, j, n_teams, n_judges) if len(evaluations) else 0
    connected = groups == 1
    fit = stats.fit(t, j, y, n_teams, n_judges) if connected else None
    adjusted = fit.quality + extra if fit is not None else None
    adjusted_rank = _ranks(adjusted, team_ids, known) if fit is not None else [0] * n_teams
    if groups > 1:
        flags.append(_flag("design-not-connected", "",
                           "judges and teams form %d separate groups: judges' leniency cannot be compared, "
                           "so there is no adjusted ranking, only the raw one" % groups))

    # The ranking the ranges and the leave-one-judge-out test are about.
    reference = adjusted if fit is not None else raw
    reference_rank = adjusted_rank if fit is not None else _ranks(raw, team_ids, known)

    # ---------------------------------------------------------------- bootstrap ranges
    if runs > 0 and fit is not None:
        boot = stats.bootstrap(t, j, y, n_teams, n_judges, runs, seed)
        samples, used = boot.quality + extra, boot.used
        lenient_samples = boot.leniency
    elif runs > 0 and len(evaluations):
        samples, used = stats.raw_bootstrap(t, y, n_teams, runs, seed) + extra, runs
        lenient_samples = None
    else:
        samples, used, lenient_samples = np.zeros((0, n_teams)), 0, None
    sample_ranks = np.array([_ranks(row, team_ids, known) for row in samples], dtype=int).reshape(used, n_teams)
    low, high, keeps = [], [], []
    for i in range(n_teams):
        if not known[i]:
            low.append(0), high.append(0), keeps.append(0.0)
        elif used == 0:
            low.append(reference_rank[i]), high.append(reference_rank[i]), keeps.append(1.0)
        else:
            column = sample_ranks[:, i]
            low.append(int(np.quantile(column, 0.025, method="lower")))
            high.append(int(np.quantile(column, 0.975, method="higher")))
            keeps.append(_r(np.mean(column == reference_rank[i])))

    # ties: teams next to each other in the ranking whose ranges overlap
    ordered = sorted((i for i in range(n_teams) if known[i]), key=lambda i: reference_rank[i])
    ties, current = [], ordered[:1]
    for a, b in zip(ordered, ordered[1:]):
        if high[a] >= low[b]:
            current.append(b)
        else:
            ties.append(current)
            current = [b]
    if current:
        ties.append(current)
    ties = [[team_ids[i] for i in group] for group in ties if len(group) > 1]
    if ordered and high[ordered[0]] > 1:
        flags.append(_flag("winner-uncertain", team_ids[ordered[0]],
                           "the first team's rank ranges from 1 to %d over the resamples" % high[ordered[0]]))

    winner = _winner(reference, team_ids, known)
    raw_winner = _winner(raw_published, team_ids, known)
    if fit is not None and raw_winner != winner:
        flags.append(_flag("rankings-differ", winner,
                           "the adjusted ranking puts %s first, the raw one %s" % (winner, raw_winner)))

    # ---------------------------------------------------------------- judges
    if fit is not None:
        residuals = fit.residuals
    else:
        residuals = y - mean[t] if len(evaluations) else np.zeros(0)
    rms = np.zeros(n_judges)
    for k in range(n_judges):
        mine = residuals[j == k]
        rms[k] = math.sqrt(float(np.mean(mine * mine))) if len(mine) else 0.0
    comparable = [k for k in range(n_judges) if n_j[k] >= MIN_FOR_OUT_OF_LINE]
    typical = float(np.median(rms[comparable])) if comparable else 0.0

    gaps_by: dict[str, list[int]] = {}
    for e in evaluations:
        if e["gapMillis"] >= 0:
            gaps_by.setdefault(e["judgeId"], []).append(e["gapMillis"])
    judges = []
    for k, judge_id in enumerate(judge_ids):
        lenient_known = fit is not None and n_j[k] > 0
        lenient = float(fit.leniency[k]) if lenient_known else 0.0
        if lenient_known and lenient_samples is not None and used > 0:
            lenient_low = float(np.percentile(lenient_samples[:, k], 2.5))
            lenient_high = float(np.percentile(lenient_samples[:, k], 97.5))
        else:
            lenient_low = lenient_high = lenient
        without, shift = _leave_out(k, t, j, y, n_teams, n_judges, extra, known, team_ids, fit is not None,
                                    reference_rank)
        if without and without != winner:
            flags.append(_flag("judge-decides-winner", judge_id,
                               "without %s the winner would be %s instead of %s" % (judge_id, without, winner)))
        if k in comparable and typical > 0 and rms[k] > OUT_OF_LINE * typical:
            flags.append(_flag("judge-out-of-line", judge_id,
                               "%s's marks are %.1f times further from the model than a typical judge's"
                               % (judge_id, rms[k] / typical)))
        gaps = gaps_by.get(judge_id, [])
        judges.append({
            "judgeId": judge_id, "evaluations": int(n_j[k]),
            "leniencyKnown": bool(lenient_known), "leniency": _r(lenient),
            "leniencyLow": _r(lenient_low), "leniencyHigh": _r(lenient_high),
            "residualRms": _r(rms[k]), "winnerWithout": without, "maxRankShiftWithout": int(shift),
            "timedEvaluations": len(gaps), "medianGapMillis": int(round(float(np.median(gaps)))) if gaps else 0,
        })

    # ---------------------------------------------------------------- teams
    teams = []
    for i, team_id in enumerate(team_ids):
        if not known[i]:
            flags.append(_flag("no-evaluations", team_id, team_id + " has no evaluation in this round"))
        elif n_t[i] < 2:
            flags.append(_flag("few-evaluations", team_id,
                               team_id + " has a single evaluation: its place rests on one judge"))
        teams.append({
            "teamId": team_id, "evaluations": int(n_t[i]),
            "rawKnown": bool(known[i]), "rawMean": _r(raw[i]) if known[i] else 0.0, "rawRank": raw_rank[i],
            "adjustedKnown": bool(fit is not None and known[i]),
            "adjusted": _r(adjusted[i]) if fit is not None and known[i] else 0.0,
            "adjustedRank": adjusted_rank[i],
            "rankLow": low[i], "rankHigh": high[i], "keepsRankShare": keeps[i],
        })

    # ---------------------------------------------------------------- criteria (F13)
    criteria = []
    marks_by: dict[str, dict[str, list[float]]] = {c["id"]: {} for c in request["criteria"]}
    for e in evaluations:  # one pass over every mark (at most 20,000 x 64)
        for m in e["marks"]:
            marks_by[m["criterionId"]].setdefault(e["teamId"], []).append(float(m["tenths"]))
    for c in request["criteria"]:
        cid = c["id"]
        by_team = marks_by[cid]
        alpha = stats.krippendorff_alpha(list(by_team.values()), "interval")
        v = np.array([value for values in by_team.values() for value in values])
        criteria.append({
            "criterionId": cid, "marks": len(v),
            "mean": _r(v.mean()) if len(v) else 0.0,
            "sd": _r(v.std(ddof=1)) if len(v) > 1 else 0.0,
            "minimum": _r(v.min()) if len(v) else 0.0, "maximum": _r(v.max()) if len(v) else 0.0,
            "alphaKnown": alpha is not None, "alpha": _r(alpha) if alpha is not None else 0.0,
        })
        if alpha is not None and alpha < ALPHA_TENTATIVE:
            flags.append(_flag("low-agreement", cid, "judges agree little on %s (alpha %.2f, below %.3f)"
                               % (cid, alpha, ALPHA_TENTATIVE)))
        elif alpha is not None and alpha < ALPHA_RELIABLE:
            flags.append(_flag("tentative-agreement", cid, "agreement on %s is only enough for tentative conclusions "
                               "(alpha %.2f, below %.3f)" % (cid, alpha, ALPHA_RELIABLE)))

    # ---------------------------------------------------------------- missing evaluations and time
    done = {(e["judgeId"], e["teamId"]) for e in evaluations}
    missing = [{"judgeId": p["judgeId"], "teamId": p["teamId"]} for p in request["assigned"]
               if (p["judgeId"], p["teamId"]) not in done]
    if missing:
        flags.append(_flag("missing-evaluations", "", "%d assigned evaluations were not received" % len(missing)))
    all_gaps = [e["gapMillis"] for e in evaluations if e["gapMillis"] >= 0]

    return {
        "roundId": request["roundId"], "software": SOFTWARE, "seed": seed, "bootstrapRuns": runs,
        "resamplesUsed": int(used), "connected": bool(connected), "groups": int(groups),
        "rangesFor": "adjusted" if fit is not None else "raw",
        "teams": teams, "judges": judges, "criteria": criteria,
        "missingCount": len(missing), "missing": missing[:MISSING_LISTED],
        "ties": ties,
        "medianGapMillis": int(round(float(np.median(all_gaps)))) if all_gaps else 0,
        "flags": flags,
    }


def _leave_out(k, t, j, y, n_teams, n_judges, extra, known, team_ids, use_model, reference_rank):
    """The winner and the largest rank change without judge k; "" and 0 when it cannot be told
    (a team would lose all its evaluations, or the rest is not connected)."""
    keep = j != k
    if not keep.any() or j[~keep].size == 0:
        return "", 0
    t_rest, j_rest, y_rest = t[keep], j[keep], y[keep]
    n_rest = np.bincount(t_rest, minlength=n_teams)
    if ((n_rest > 0) != known).any():
        return "", 0
    if use_model:
        rest = stats.fit(t_rest, j_rest, y_rest, n_teams, n_judges)
        if rest is None:
            return "", 0
        scores = rest.quality + extra
    else:
        with np.errstate(invalid="ignore", divide="ignore"):
            scores = np.bincount(t_rest, weights=y_rest, minlength=n_teams) / n_rest + extra
    ranks = _ranks(scores, team_ids, known)
    shift = max((abs(ranks[i] - reference_rank[i]) for i in range(n_teams) if known[i]), default=0)
    return _winner(scores, team_ids, known), shift
