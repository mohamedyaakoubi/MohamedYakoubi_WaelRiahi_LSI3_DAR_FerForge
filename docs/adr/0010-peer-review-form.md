# ADR 0010: Peer-review form built from the course grading grid

**Status:** Accepted, 2026-11-24

## Context

The course includes a peer evaluation in which students grade other teams and are themselves graded on giving constructive feedback. The form must be quick to fill in and must produce feedback that helps the reviewed team.

## Decision

- Only criteria a reviewer can observe from the repository and the video (listed in [design §10](../design.md#10-peer-review-mode-f21)). The interview, the peer-evaluation grade itself and the deadline point are left out; the deadline point is filled in by the system.
- A comment per criterion is optional, but required for a score of 0, a full mark, or below half of the criterion's maximum: an extreme or low score without a reason does not help the team.
- A final comment is required in two parts, "What works" and "What to improve".
- Reviewers are anonymous to the team they review and visible to the teacher.
- Labels are in English with the grid's original French wording under each criterion, so the translation cannot be disputed.
- The AI may point out a vague or rude comment; it never blocks or rewrites it.

## Consequences

The grid is a data file read by the form, so a teacher can change criteria without code changes.
