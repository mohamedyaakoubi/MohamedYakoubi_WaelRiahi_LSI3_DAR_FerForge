# ADR 0006: The server's clock decides, and deadlines are measured on a monotonic clock

**Status:** Accepted, 2026-11-24

## Context

A judge can change the date of a laptop. An administrator can change the date of the server. Either must not change which scores count.

## Decision

- Only the server decides whether a score arrived in time. Laptop clocks are never used for a decision.
- A round's deadline is stored as "elapsed time since the round opened" and checked against Java's monotonic clock (`System.nanoTime()`), which does not move when the system date changes. The wall-clock time is recorded for display only.
- Laptops show a countdown sent by the server and count down with their own monotonic clock.
- Round openings and closings are anchored on Hedera (ADR 0005), whose consensus timestamps give an outside record of when they happened.

## Consequences

Tests set the system date forward and back during a round and check that nothing changes (threat model T7, T8). A server restart during a round ends that round's monotonic reference, so a restart closes open rounds and the organizer reopens them with a recorded reason.
