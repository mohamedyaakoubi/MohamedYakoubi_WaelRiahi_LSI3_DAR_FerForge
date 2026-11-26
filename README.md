# Fer forgé

A distributed jury system for hackathons, project defences and peer reviews. Judges score teams from their own laptops, every screen shows the ranking a moment later, and nobody, the organizers included, can change or drop a score afterwards without the audit showing where.

Mini project of the course *Développement d'applications réparties* (LSI 3, Faculté des Sciences de Sfax, 2026-2027).

> Status: in progress. The walking skeleton runs: a judge signs a score, the server checks and records it over RMI, and the new ranking reaches the projector through JMS. Later slices add rounds and the grading grid, presence, the ledger anchoring, the fairness service and the public page.

## How it works, in short

1. Each judge's app signs every score with the judge's own key and sends it to the score server (Java RMI).
2. The server checks the deadline with its own clock, appends the score to a hash-chained record and returns a signed receipt.
3. The new ranking is pushed to every screen (JMS) and to browsers (WebSocket).
4. The record's fingerprint is published on the Hedera testnet, so a later rewrite would be visible.
5. A Python service, called through CORBA, checks fairness between judges.

## Distributed technologies

| Technology | Role |
|---|---|
| RMI and its registry | Commands: enroll, submit a score, open and close rounds |
| JNDI | Looking up the server and the broker by name |
| JMS (ActiveMQ) | Live events to every screen |
| UDP sockets | Presence heartbeats every 2 seconds |
| TCP sockets | Link between the score server and the CORBA bridge |
| CORBA | Java to Python calls for the fairness analysis |

Details: [docs/design.md](docs/design.md) · decisions: [docs/adr/](docs/adr/) · security: [docs/threat-model.md](docs/threat-model.md) · tests: [docs/test-strategy.md](docs/test-strategy.md)

## Build and test

You need JDK 25 (for example Eclipse Temurin 25). The Maven wrapper downloads the right Maven version.

```
./mvnw verify          # Windows: mvnw.cmd verify
```

This builds the six modules and runs every test, including one test that starts the whole skeleton (registry, server, broker) in one JVM. Mutation testing, which checks that the tests catch planted faults, runs after an install:

```
./mvnw install
./mvnw -pl common,messaging,server org.pitest:pitest-maven:mutationCoverage
```

| Module | What it is |
|---|---|
| `common` | Values sent over RMI, the remote interface, canonical JSON, Ed25519 signatures, the deserialization allow-list |
| `messaging` | The live ranking on a JMS topic: publisher, subscriber, event format |
| `server` | The score server: rounds, enrollment, scoring rules, the hash-chained record, RMI and JNDI, the embedded broker |
| `judge-app` | The judge's window (JavaFX) |
| `projector-app` | The projector's live ranking (JavaFX) |
| `judge-bot` | A judge without a window, for delay measurements and load tests |

## Run the walking skeleton on one computer

1. Start the server. Choose an enrollment code for each judge; codes are one-time passwords, so do not reuse real ones:

   ```
   FERFORGE_ENROLL_CODES="judge-1:PICK-A-CODE" java -jar server/target/ferforge-server.jar
   ```

   It prints the ports it listens on and the fingerprint of its receipt key. Its record and key are kept in the folder `data`.

2. Open the projector: `./mvnw -pl projector-app javafx:run`

3. Open the judge app: `./mvnw -pl judge-app javafx:run`. Press **Connect**, type the enrollment code and your name, press **Enroll**, then pick a team and a mark and press **Send score**. The window shows the receipt's record position, whether the receipt's signature is genuine, and how long the call took. The projector updates at the same moment.

4. Or let the bot send scores and measure the delays:

   ```
   FERFORGE_HOST=localhost FERFORGE_ENROLL_CODE="PICK-A-CODE" java -jar judge-bot/target/ferforge-judge-bot.jar
   ```

To use another computer, set `FERFORGE_HOST` to the server's address before starting the judge app, the projector or the bot.

### Server settings

| Variable | Default | Meaning |
|---|---|---|
| `FERFORGE_ENROLL_CODES` | none | `judge-id:CODE` pairs separated by commas; never logged |
| `FERFORGE_TEAMS` | `team-A,team-B` | Teams of the round |
| `FERFORGE_ROUND_ID` | `R1` | Round name |
| `FERFORGE_ROUND_SECONDS` | `3600` | Round length, measured on the server's monotonic clock |
| `FERFORGE_DATA` | `data` | Folder of the record and the receipt key |
| `FERFORGE_RMI_PORT` | `1099` | RMI registry |
| `FERFORGE_OBJECT_PORT` | `1100` | The remote score service |
| `FERFORGE_BROKER_BIND` | `tcp://0.0.0.0:61616` | The JMS broker |
| `FERFORGE_RMI_HOSTNAME` | chosen by Java | The address written into RMI stubs, which clients call back; on the cloud machine, its private-network address |

## Deployment

The server runs as a container on one cloud machine ([deploy/server.Dockerfile](deploy/server.Dockerfile), [deploy/vm-startup.sh](deploy/vm-startup.sh)). Its RMI and JMS ports are published on a private network (Tailscale) only and never face the internet; the machine itself has no SSH or RDP access from the internet.

## Team

| Member | Main areas |
|---|---|
| Mohamed Yakoubi | Score server (RMI, JNDI), signatures and record, ledger anchoring, judge and organizer apps, AI helpers, deployment |
| Wael Riahi | Messaging (JMS), presence (UDP), web gateway and public page, projector, judge bots, CORBA bridge, fairness analysis |
