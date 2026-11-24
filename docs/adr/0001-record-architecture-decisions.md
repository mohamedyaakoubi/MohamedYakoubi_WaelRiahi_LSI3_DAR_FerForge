# ADR 0001: Record architecture decisions

**Status:** Accepted, 2026-11-23

## Context

The project is built by two people over a short period, in slices. Decisions about technology, hosting and security must stay visible together with their reasons, so that a later change does not undo a choice whose reason still holds.

## Decision

Each significant decision gets a numbered file in `docs/adr/`. Numbers are never reused. When a decision changes, its file is amended in place with a dated section (`## Update, <date>: ...` or `## Superseded: <what>, <date>`) instead of a new file, so the old reasoning stays next to the new one. A rejected or reverted decision keeps its file and says what would have to change before it is tried again. A decision that was verified on real machines says what the verification does not prove.

## Consequences

The reasons behind the design are found in one place, and the design document ([design.md](../design.md)) links here instead of repeating them.
