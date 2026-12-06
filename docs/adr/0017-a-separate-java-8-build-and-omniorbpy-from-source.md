# ADR 0017: A separate Java 8 build for the bridge, omniORBpy from source, one shared IDL file

**Status:** Accepted, 2026-12-06

## Context

ADR 0002 decided on a Java 8 process for CORBA and ADR 0009 on a Python analysis. Building them raised four questions:

- The main Maven build requires Java 25, and the CORBA classes and the `idlj` compiler exist only in older JDKs. One build cannot hold both.
- Debian trixie has no Python 3 package of omniORBpy, the CORBA library for Python.
- Java 8 and Python both need code made from the same IDL file (the contract between them).
- The Java side must find the Python object without a person copying an address.

## Decision

- **Folders.** `idl/FerForge.idl` is the only copy of the contract. `corba-bridge` is a Maven project of its own, outside the main build's module list, built in a `maven:3.9-eclipse-temurin-8` container. `fairness` is the Python service. Stubs are made from the IDL at build time, by `idlj` and by `omniidl`, and never committed.
- **omniORB and omniORBpy 4.3.5 are built from source** in `deploy/fairness.Dockerfile`. Both downloads are checked against a pinned SHA-256. Python is 3.14: omniORBpy's release notes name support for 3.14, and do not mention 3.15.
- **No naming service.** The Python object has a fixed key, so its address is `corbaloc::fairness:2809/FerForgeFairness` (host, port, key). One process less to run and protect.
- **The bridge keeps its tools on the last versions that run on Java 8:** JUnit 5.14 and PIT 1.17.4 (PIT 1.18 raised its minimum to Java 11).
- **numpy only.** The model is a small linear system and Krippendorff's alpha a short formula, so scipy, statsmodels and the `krippendorff` library of ADR 0009 are not in the service. The tests compare our alpha with that library and with a published example.
- **The assignment planner is in the score server**, not in Python: a round must be able to open when the analysis service is down.
- **The report travels outside the engine's lock.** The engine checks the organizer's signed command and copies the scores; the call to the bridge runs after the lock is free, so a slow analysis never holds up a judge.

## Alternatives rejected

- Maven toolchains (one Maven run using two JDKs): every developer and the CI would need both JDKs installed, and the rule that requires Java 25 would need exceptions.
- The JDK's naming service (`orbd`): it works, but adds a process whose only job is to return one address that never changes.
- JSON inside one CORBA string: simpler, but the IDL would no longer describe the data, which is the reason to use CORBA here.

## Consequences

Three builds instead of one; `corba-bridge/integration-test.sh` runs the two new ones together, with a real call from Java to Python. The fairness image takes several minutes to build the first time. The limits on a request exist twice, in the bridge and in the Python service; each side has tests at the exact values.
