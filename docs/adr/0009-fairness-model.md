# ADR 0009: Fairness model: team quality plus judge leniency, fitted on all scores

**Status:** Accepted, 2026-11-24

## Context

Judges score different subsets of teams, and some judges are harsher than others. A plain average favours the teams that happened to meet a generous judge.

## Decision

- Each score is modelled as team quality plus judge leniency plus noise, fitted on all scores together. A judge's leniency is estimated from the teams that judge shares with others.
- Before a round, the assignment planner checks that the judges' sets of teams overlap (a connected design); otherwise leniency cannot be estimated and only raw scores are shown.
- Ranks are recomputed many times on resampled scores (bootstrap) to give each team a rank range; overlapping ranges are shown as ties.
- Agreement between judges is measured per criterion with Krippendorff's alpha, which accepts missing scores.
- The influence of each judge is tested by leaving that judge out; a winner that changes is flagged.
- The service only raises flags. The organizer chooses which ranking counts, and the choice is recorded and anchored.

## Alternative rejected

Rescaling each judge's scores on their own (z-scores per judge). The author of the Gavel judging system warns that when each judge sees only a small part of the entries, this "could harm good entries, and it could also give an undeserved boost to bad entries" (anishathalye.com, "Designing a Better Judging System"): a judge who saw only strong teams looks generous.

Pairwise comparison (Gavel's own method) was also considered; the course's grading grid gives scores per criterion, so this project keeps scores.

## Consequences

The analysis runs in Python (numpy, scipy, statsmodels, krippendorff), called through CORBA.
