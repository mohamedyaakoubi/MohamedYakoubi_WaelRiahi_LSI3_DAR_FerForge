# ADR 0011: No application framework

**Status:** Accepted, 2026-11-26

## Context

The course's technologies are the subject of the project: the grading grid has a part for how RMI, JNDI, JMS, CORBA and sockets are used. Application frameworks wrap these mechanisms in their own abstractions (dependency-injection containers, message templates, remoting exporters), so the code would show the framework's API instead of the mechanisms. The server is small: one process with an RMI registry, one remote object, an embedded broker and a record file.

## Decision

- Plain Java SE 25 plus a few libraries, each with one job: Jackson (canonical JSON), ActiveMQ (the JMS broker and client), JavaFX (desktop windows), SLF4J (the broker's log output). No Spring, no Jakarta EE application server, no dependency-injection container.
- RMI with a registry and JNDI lookups as in the course's TP5; the JMS publisher and subscriber written against the Jakarta JMS API as in TP7.
- Each process wires its objects by hand in one place (the server's `FerForgeServer`, each app's main window).

## Consequences

- Every remote call and every message is visible in our own code, which is what the project must show and what the team must explain at the interview.
- Fewer dependencies to pin and update (threat model T17), and no remoting endpoint or deserialization path beyond the ones we filter (T1).
- We write the wiring and the settings parser ourselves, so each has its own tests (`ServerConfigTest`, `WalkingSkeletonTest`).
- If the web gateway (slice S9) needs an HTTP and WebSocket server, a small embedded library is chosen then, after its own check of current versions, instead of a full framework.
