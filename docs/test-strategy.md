# Fer forgé: test strategy

The project uses **shift-left testing**: faults are looked for at design time and in tests written before the code, not after release. In practice that means threat modeling and a failure mode analysis before each slice, **test-driven development (TDD)** for every guard, and **mutation testing** to check that the tests really catch faults.

## 1. Before code: threat modeling and failure mode analysis

For every slice, before writing code:

1. List the slice's requirements by id ([design §2](design.md#2-requirements)).
2. **Threat modeling with STRIDE** (spoofing, tampering, repudiation, information disclosure, denial of service, elevation of privilege): add the slice's rows to the [threat model](threat-model.md).
3. **Failure mode and effects analysis (FMEA)**, in a light form: for each remote call or message, what can fail (network cut in the middle of a call, broker down, registry down, a message delivered twice or late, two clients acting at the same moment, a slow answer, invalid input), its effect, and the defence.
4. **TDD (red, green, refactor):** every row becomes a test written first. It must fail on the code before the change (red), pass after it (green), and only then is the code cleaned up.

## 2. Test levels

| Level | Tool | What it proves |
|---|---|---|
| Unit testing | JUnit 6 | Rules: score ranges, deadlines, signatures, fingerprints, fairness formulas |
| Randomized testing with fixed seeds | JUnit, `java.util.Random` with a printed seed | Invariants over many generated cases (for example: a score is counted at most once whatever the order and repetition of deliveries); the seed lets a failure be replayed |
| Concurrency testing | JUnit, thread pools and latches, repeated runs | Shared state under parallel submissions: no lost or double score, no submission accepted after the close (`ScoringConcurrencyTest`) |
| Integration testing with real middleware | Embedded ActiveMQ broker, an RMI registry on a free port, embedded PostgreSQL | The real protocols, not mocks |
| Fault injection | A reset of the cloud machine, `docker pause` on the server, a stuck JMS subscriber, RMI time limits | What a judge sees when the server vanishes, freezes or a screen stops reading (`docs/load-test.md` section 4, `BrokerSetupTest`, `RmiTimeoutsTest`) |
| Mutation testing | PIT | The tests catch planted small faults; at least 70% on each module's core classes |
| Security testing | JUnit | The deserialization filter refuses unknown classes, tampered records are detected, replays refused, date changes do not move a deadline |
| End-to-end testing on real machines | The cloud machine, laptops on the private network, Windows Sandbox (a clean copy of Windows), judge bots | The **walking skeleton** (a thin path through every component, built first) and every network slice on more than one machine |
| Load testing | Judge bots and WebSocket clients (`load-test` module) | 30 judges and 100 viewers; median and 95th percentile delay from "send" to "shown" |

## 3. Rules

- **Negative controls:** a check that has never been seen to fail is not trusted, so each new guard is made to fail once on purpose.
- **Pre-commit testing of the staged state:** tests run on exactly what is committed, never only on the working folder.
- **Reproducible measurements:** results are saved as files with their date, the machine and the command that produced them.
- **Multi-machine runs:** a green run on one machine says nothing about another, so network slices run on at least two.

## 4. Definition of done

Each slice is done only when: every requirement id of the slice has a test that failed before and passes after; threat and failure rows are written and tested; all tests pass; the mutation score on the slice's core classes is at least 70%; network slices ran on at least two real machines; the documents are updated; the other team member reviewed the change.

## 5. What mutation testing covers, and what it leaves out

PIT runs on `common`, `messaging`, `server` (the planner and the fairness client included), `judge-app` and `audit-tool` (`./mvnw -pl common,messaging,server,judge-app,audit-tool org.pitest:pitest-maven:mutationCoverage`) and fails the build below 70% in any of them. In `judge-app` it mutates the judge's outbox, its delivery, the client, the heartbeat sender, the session that ties them together and the status texts, and leaves out the two JavaFX screens.

Left out, on purpose:

| What | Why | What covers it instead |
|---|---|---|
| `FerForgeServer` (the server's wiring class) | It only starts the broker, the registry and JNDI. It installs the JVM-wide deserialization filter and opens network ports, which PIT's worker process cannot host (PIT talks to its worker through Java serialization). Its rules live in classes PIT does mutate (`ServerKeys`, `ServerConfig`, the engine's parts, `Journal`, `FeedbackStore`). | `WalkingSkeletonTest`, in every normal build |
| `WalkingSkeletonTest` as a PIT test | Same reason: it needs the JVM-wide filter. | It runs in every normal build |
| The JavaFX screens (`JudgeApp`, `EvaluationFormView`, `ProjectorApp`, the organizer's `ConsoleApp`) and the other apps and tools | Screens and small clients; their logic has unit tests (`EvaluationForm`, `JudgeStatus`, `RankingBoard`, `ProjectorStatus`, `OrganizerClient`, `OrganizerCli`, `EventFile`, `CodesFile`, `ConsoleModel`, `ConsoleConnection`, `BotEvaluation`, `OutboxRun`). | Unit tests, and the two-machine run of each slice |
| The load tool (`load-test`) | A measuring tool, not part of the running system; its own numbers are checked against hand-made logs. | `LoadPlanTest`, `EventLogTest`, `LoadReportTest`, `StatsTest`, `ResetProbeTest`; the runs in [load-test.md](load-test.md) |
| `DeploymentFilesTest` reads `deploy/` files | It checks text the build never runs (the start script and the image file); a mutant in Java code cannot change it. | It fails when a lock on the server container is removed (seen failing before the S11 hardening) |

Mutants that survive on purpose, because no test can see them:

| Mutant | Why it survives |
|---|---|
| `Journal.append`: the call to `FileChannel.force` removed | `force` only matters if the machine loses power between the write and the disk flush. A test cannot cut the power; the call stays because a receipt must never name a record that a power cut could erase. |
| `FeedbackStore.append`: the call to `FileChannel.force` removed | Same reason: the words of an evaluation must be on disk before the record entry that points to them (ADR 0012). |
| `OwnerOnlyFiles.write`: the call to `FileChannel.force` removed | Same reason: the new content must be on disk before the rename makes it the file, so a power cut never leaves an empty outbox or key file. |
| `JudgeClient.lookUp`: the call to `Context.close` removed | Closing frees what the lookup holds, which no test can observe; the app looks the service up again after each failure, so over a long network cut unclosed lookups would pile up. |
| `EventState.finishReplay`: the call to `Round.close` removed for a round the record shows closed | The round is rebuilt with no time left, so it is already closed; the call only says so plainly. `RoundsTest` checks that a closed round stays closed after a restart. |
| `Jms.factory`: the call to `setTrustAllPackages(false)` removed | ActiveMQ already trusts no package by default; the call keeps that choice visible and safe from a changed default. |
| `SerialFilters.installJvmFilter`: the call to `install` (no test reaches it under PIT) | It sets the filter for the whole JVM, once, which PIT's worker cannot host. Every program calls it at start (the server, the judge app, the projector, the bot, the organizer tool and the console); the decision it makes lives in `install`, which has its own tests. |
| `AuditCli.main`: the call to `System.exit` | It ends the JVM, which no test can host. The decision it passes on, the exit code, comes from `AuditCli.run`, which `AuditCliTest` checks for 0, 1 and 2. |
| `OffsiteCopy.report`, `AnchorWorker.report`: the log line and its "changed?" test | They only write the state to the server's log; the state itself (`state()`) is checked by the tests. |
| `AuditCli.indexOfProblems`: `i >= 0` made `i > 0` | The report always starts with its title, so the problems line is never at position 0. |
| `RestoreCli.main`, `AnchorTopicCli.main` | Thin command-line entries that end the JVM; their work is in `Restore` and `AnchorTopicCli.topicCreation`, which have tests, and both were run for real (the performed restore, the live topic). |
| `BrokerSetup.authentication`: the calls naming the anonymous user and group removed | ActiveMQ's own defaults are the same names; the calls keep the names the access rules use visible and safe from a changed default. |
| `BrokerSetup.authorization`: write and admin rights on the advisory topics removed | ActiveMQ's documentation gives every client these rights on its advisory topics; our tests' clients happen not to use them, but other client paths (temporary destinations, a reconnecting failover client) may. Readers still cannot write to the event topics (`BrokerSetupTest`). |
| `CommentChecks`: four boundary changes (the memory of 2,000 answers, the 64-character id limits, the mark equal to the maximum) | From slice S8, not changed by the security pass; listed for the next pass on that class. |
| `JdbcOffsiteStore` (only when run as root) | PostgreSQL refuses to run as root, so its tests skip in a root container; in CI, which is not root, they run and kill these mutants. |
| `BridgeClient.readLine`: `count < 0` made `count <= 0` | Equivalent: a read into a buffer that is not empty never returns 0. |
| `Bridge.call`, `LineServer.accept` (bridge): `setDaemon(true)` removed | It only lets the JVM end while a call or a connection thread still runs; no test can end the JVM. |
| `LineServer.answer` (bridge): the log line removed | The log names an error's class; `BridgeTest` checks the same rule where it matters, in `Bridge.reason`. |

### The bridge and the Python service (slice S7)

The CORBA bridge is a Java 8 build of its own (ADR 0017), so it runs PIT 1.17.4, the last line for Java 8: `mvn test-compile org.pitest:pitest-maven:mutationCoverage` in `corba-bridge`, in a `maven:3.9-eclipse-temurin-8` container, with the same 70% threshold. It leaves out `BridgeMain` (wiring only) and `CorbaAnalyser` (a call to the live Python service, covered by `CorbaIntegrationTest`), and does not run `SerialFilterTest` under PIT, for the same reason as the main build: PIT's worker uses Java serialization.

Python has no mutation tool in the build. Instead, a short script planted faults in the analysis code (a comparison, an operator or a number changed, one at a time) and ran the tests for each; the survivors were read and the cases they revealed got tests. The rest are thresholds whose exact value no test pins (2.5 times the median spread, the alpha limits), unknown values written as 0 next to a `Known` flag that is false, and guards for situations the earlier checks already exclude.
