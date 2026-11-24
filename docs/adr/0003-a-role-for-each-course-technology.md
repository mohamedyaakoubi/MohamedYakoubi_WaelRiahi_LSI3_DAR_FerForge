# ADR 0003: One clear role for each course technology

**Status:** Accepted, 2026-11-24

## Context

The project must show sockets, RMI, JNDI, CORBA and JMS. Using a technology where another fits better would make the design harder to defend.

## Decision

| Technology | Role |
|---|---|
| RMI and its registry | Commands that need an answer: enroll, submit a score, open or close a round |
| JNDI | Name lookup of the server and the broker, so addresses change in one place |
| JMS (publish and subscribe) | Live events to every screen, with durable subscriptions for catch-up |
| UDP | Heartbeats every 2 seconds; a lost one is replaced by the next |
| TCP | The line protocol between the score server and the Java 8 CORBA bridge |
| CORBA | The call from Java to the Python analysis service, defined by an IDL file |

## Consequences

Each technology has an owner and its own tests. JMS never carries commands, and RMI never broadcasts.
