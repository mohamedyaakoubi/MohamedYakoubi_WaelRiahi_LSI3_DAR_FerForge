# Fer forgé: design

Fer forgé is a distributed jury system. Judges score teams from their own laptops, every screen shows the ranking a moment later, and nobody, the organizers included, can change or drop a score afterwards without the audit showing where.

This document is the single description of the system: what it must do, how it is built and why. Decisions with a history are in [`docs/adr/`](adr/); security analysis is in [`threat-model.md`](threat-model.md); the test method is in [`test-strategy.md`](test-strategy.md). Section numbers are stable: new sections are appended, never renumbered.

## 1. The one behaviour

**A judge's signed score reaches every projector and viewer screen within a second, and nobody can later change or drop it without the audit showing where.** Every other feature is secondary to this one.

## 2. Requirements

Every requirement has a stable id. Tests, commits, pull requests and decision records name the ids they cover.

### 2.1 Functions

| Id | Requirement |
|---|---|
| F1 | An organizer creates an event (teams, judges, grading grid), then opens and closes rounds. The server's clock decides when a round is open. |
| F2 | Judge enrollment: the organizer gives each judge a one-time code; the judge app creates a key pair; the server binds the public key to the judge. |
| F3 | The scoring form is built from a grid file: for each criterion, a score within its maximum and step. |
| F4 | A score is signed by the judge (Ed25519) and carries a unique id, the round, the team, the judge and a round nonce. The server answers with a signed receipt (score id and position in the record). |
| F5 | Offline outbox: scores that cannot be sent wait on the laptop and leave when the network returns. A score sent twice counts once. A score that reaches the server after the round closed is refused, and the app warns before the deadline that a score is not yet sent. |
| F6 | The live ranking is pushed to the desktop apps and the projector (JMS topic) and to browsers (WebSocket). Events carry sequence numbers; a client that missed events asks for everything after the last number it saw. |
| F7 | Presence: each laptop sends a signed heartbeat every 2 seconds over UDP; the organizer sees who is online and which scores are missing. |
| F8 | Conflict of interest: a judge never scores their own team. In peer review, a student never reviews their own team. |
| F9 | Assignment planner: each team gets k reviewers, and the judges' sets of teams overlap, so their scales can be compared. Checked before a round opens. |
| F10 | Every accepted score and every round event is appended to a hash-chained record. An audit tool that anyone can run checks the whole record. |
| F11 | The fingerprint of the latest record is published on the Hedera testnet (Consensus Service) every few seconds and at every round opening and closing, on a topic that has no admin key. The audit checks these anchors and their consensus timestamps. |
| F12 | Fairness analysis (Python, called through CORBA): a model of team quality plus judge leniency fitted on all scores, rank ranges by bootstrap, agreement per criterion (Krippendorff's alpha), and the influence of each judge on the winner. It only raises flags; the organizer decides which ranking counts, and that choice is recorded and anchored. |
| F13 | Analytics view: score spread per criterion, judge leniency with error bars, agreement, missing scores, time per evaluation, rank stability. |
| F14 | AI helpers (Gemini 3.8 Flash): (a) before sending, the judge app points out a comment that disagrees with its score, and the judge decides; (b) a feedback digest per team in which every sentence links to the comment it came from, shown to teams only after the organizer approves it; (c) a plain-words summary of the analytics whose numbers are copied from the computed results. AI never changes a score, a ranking or a fairness flag. |
| F15 | AI cost control in the server: every model call goes through a metered client that checks the worst-case cost against caps (in total, per day, per judge, per organizer) before the call, logs only numbers (never text), refuses unknown paid calls, and counts one button press once. |
| F16 | A public web page shows the live ranking and the audit status in any browser, with nothing to install. |
| F17 | Organizer console (desktop): events, rounds, enrollment codes, presence, missing scores, extending a round with a reason (recorded and anchored), audit, fairness, approval of AI digests. |
| F18 | Judge app (desktop): enrollment, scoring form, outbox, a countdown driven by the server, receipts. |
| F19 | Projector screen: live ranking, scores received per team, time left in the round. |
| F20 | Judge bots: headless clients that send real signed scores, for load tests and demonstrations. |
| F21 | Peer-review mode (section 10). |

### 2.2 Qualities

| Id | Requirement |
|---|---|
| N1 | Real time: updates are pushed, never polled; the path from "send" to "shown" does no slow work; the end-to-end delay is measured (median and 95th percentile) and the measured numbers are published. |
| N2 | Load: 30 judges and 100 viewers at once, measured. |
| N3 | Independence: the servers run on a cloud machine in containers; no developer laptop needs to stay on. |
| N4 | Cost: the cloud machine runs on student credit only, with budget alerts and an automatic stop. |
| N5 | Every other service runs on a free plan (database copy, web page hosting, private network, ledger testnet). |
| N6 | Security: threat model (STRIDE) and OWASP ASVS 5.0.0 Level 2 checked slice by slice; deserialization allow-lists; internal ports never public; TLS everywhere; key handling; rate limits; defences against clock manipulation. |
| N7 | Reliability: reconnection with catch-up, the offline outbox, recovery after a server or broker restart, and a backup that has been restored at least once. |
| N8 | Tested on several real machines (section 8.4). |
| N9 | Code quality: one logical change per commit, tests on every commit, a mutation-testing threshold, CI on every pull request. |
| N10 | Course coverage: TCP and UDP sockets, RMI with its registry, JNDI lookup, CORBA (IDL, ORB, stubs and skeletons, Java to Python), JMS (broker, publish and subscribe), a graphical interface, threads and synchronisation, Docker, TLS and an outside API. |
## 3. Architecture

### 3.1 Components

| Component | Runs on | Technology | Job |
|---|---|---|---|
| Score server | cloud machine (container) | Java 25, RMI + JNDI, embedded ActiveMQ broker | Accepts signed scores, enforces deadlines, appends to the record, publishes events |
| Anchor worker | cloud machine (container) | Java 25, Hedera SDK | Publishes the record's fingerprint to the Hedera testnet |
| CORBA bridge | cloud machine (container) | Java 8 (built-in ORB, `idlj` stubs), TCP socket | Translates the server's requests into CORBA calls to the Python service |
| Fairness service | cloud machine (container) | Python, omniORBpy servant, statistics libraries | Fairness analysis, analytics (the metered AI helpers are in the score server, ADR 0019) |
| Web gateway | cloud machine (container) | Java 25, HTTP and WebSocket | Feeds browsers from the JMS topics; serves the audit record |
| Judge app, organizer console, projector | laptops | Java 25, JavaFX | The people's screens |
| Judge bots | any machine with Docker | Java 25 | Load and demonstration clients |
| Audit tool | anywhere | Java 25 command line | Verifies the record, the signatures and the anchors |
| Public page | Vercel | static HTML and JavaScript | The ranking and audit status for anyone |

### 3.2 Network

```
 laptops (judge, organizer, projector)              browsers
        |  private network (Tailscale)                 | HTTPS / WSS
        |  RMI, JMS, UDP inside WireGuard (no TLS yet) |
        v                                              v
 +--------------------------- cloud machine ------------------------------+
 | score server --JMS--> web gateway           anchor worker --> Hedera    |
 |      |  ^                                                      testnet  |
 |      | TCP (internal)                                                    |
 |      v                                                                   |
 | CORBA bridge --CORBA (IIOP)--> Python fairness service                  |
 | score server --HTTPS--> Gemini (metered helpers, ADR 0019)               |
 +------------------------------------------------------------------------+
        | copy of the record (TLS)
        v
      Neon PostgreSQL (off-site copy)
```

RMI, JMS, CORBA and UDP ports are reachable only inside the cloud machine's container network and over the private network. Only the web gateway faces the internet, over HTTPS.

### 3.3 Why each course technology is where it is

| Technology | Role here | Why it fits this role |
|---|---|---|
| RMI + Registry | Commands from apps to the server (enroll, submit, open and close rounds) | Typed request and answer between Java programs, with remote exceptions |
| JNDI | Apps and services look up the server and the broker by name | One place to change addresses between laptop tests and the cloud |
| JMS (ActiveMQ) | Fan-out of live events to every screen; durable subscriptions for catch-up | Publish and subscribe decouples the server from the number of screens |
| UDP | Presence heartbeats | Small, frequent, loss-tolerant messages: a lost heartbeat is replaced 2 seconds later |
| TCP socket | Link between the score server and the CORBA bridge | A simple line protocol between the Java 25 and Java 8 processes |
| CORBA | Calls from Java to the Python analysis service | The course technology made for programs in different languages, with an IDL contract |

### 3.4 Who uses what

Two groups of people. The few who **run** an event install an app and join the private network; **everyone else** uses a browser and installs nothing.

| Person | Uses | Reaches the cloud machine through | Installs |
|---|---|---|---|
| Organizer (for peer review: the teacher) | organizer tool or the organizer console | private network: RMI for commands, JMS for presence and the ranking | Java app and Tailscale |
| Judge (a jury member scoring teams) | judge app | private network, RMI | Java app and Tailscale |
| Room screen (the projector in the room) | projector app | private network, JMS | Java app and Tailscale |
| Peer (a student reviewing another team) | peer-review form on the public page | the public page, HTTPS | nothing |
| Viewer (audience, teams, the teacher watching) | live ranking and audit status on the public page | the public page, HTTPS | nothing |

The desktop side exists because the course's technologies (RMI, JMS, CORBA, sockets) are spoken by Java programs; the RMI and JMS ports stay on the private network. The web side exists for people who should install nothing; its only door is the web gateway.

## 4. Record and integrity

- Each accepted score or round event becomes one record: sequence number, type, payload, the fingerprint (SHA-256) of the previous record, the server's receive time, the judge's signature for scores, and the record's own fingerprint. Fingerprints are computed over a canonical JSON form (keys sorted, no spaces, UTF-8).
- The record is an append-only journal written and flushed to disk before a receipt is returned. A copy is sent to Neon after the receipt, never before it.
- Judges sign with Ed25519 keys created on their own laptops; the server only stores public keys, so it cannot sign in a judge's name.
- Every 10 seconds while the record grows, and at once when a round opens, is extended or closes, the anchor worker publishes the latest fingerprint to a Hedera Consensus Service topic on the testnet, created without an admin key (nobody can change or delete it) and with one submit key (ADR 0016). An anchor holds the event's name, a position and a fingerprint, never scores or names, in one message of at most 1024 bytes.
- The audit tool (`audit-tool`, slice S5) recomputes every fingerprint, checks every score against the key its judge enrolled with and every organizer action against the organizer's key, checks the comments against the fingerprints the judges signed when the comments file is given, and (slice S6) checks that the published anchors match the record at their positions. It needs no secret and no server: only a copy of the record.
- From S5 each record written by an organizer command (event, codes, team on time, rounds) carries that command with the organizer's signature, so anyone can check the organizer ordered it. Records written before S5 have no such signature, and the audit reports them as written before commands were recorded.
- The words of an evaluation (comments, the two parts of the final comment, bonus reasons) are kept in a separate store. The record holds their SHA-256 fingerprint, and the judge's signature covers it, so anyone can audit the marks and fingerprints without reading the words; the words go only to the team they are about (ADR 0012).
- Judge ids are pseudonyms chosen by the organizer; names never reach the server, so the record cannot reveal who reviewed whom.
- At start, the whole state (organizer, event, codes, judges, rounds, evaluations) is rebuilt from the record. A round that was open resumes for the time the record still allows, with the same nonce; the resume is itself a record.

## 5. Time

- The server's clock decides. A round's deadline is measured as elapsed time on a monotonic clock since the round opened, so changing the system date during a round moves nothing.
- Laptops show a countdown received from the server and count down with their own monotonic clock; their wall clock is never used for a decision.
- Round openings and closings are anchored on Hedera, whose consensus timestamps give an outside record of when they happened.

## 6. Interfaces (first version, completed slice by slice)

- RMI: `ScoreService` (enroll, current round, submit a signed evaluation) and `OrganizerService` (bind the organizer's key once, then signed commands: create-event, issue-codes, revoke-code, set-on-time, open-round, extend-round, close-round, status, progress, plan, fairness, choose-ranking), exported on fixed ports and registered under JNDI names. The calls travel inside the private network's WireGuard encryption; RMI has no TLS of its own yet (threat model T12). Each judge has an allowance of calls on `ScoreService` and on the AI service (T76): a call over it is answered "wait" at once, and the judge app keeps the evaluation waiting.
- JMS topics: ranking (the broker keeps its last message, so a screen that starts or reconnects catches up at once: ADR 0013), presence (who is online and the refused heartbeats, every 2 seconds; also kept by the broker), rounds, audit head; JSON text messages only. Only the server may publish: its publisher logs in with a password made at random at each start, and every other connection may only read (T77).
- UDP heartbeat (slice S4): judge id, sequence number and an Ed25519 signature made with the judge's enrollment key, at most 512 bytes, to port 9876 on the private network, every 2 seconds. It carries no time from the laptop: the server dates it with its own monotonic clock, and the sequence number only has to grow (ADR 0015, which replaces the HMAC of the first version).
- TCP bridge protocol: one JSON request and one JSON answer per line, at most 4 MiB each: `{"op":"ping"}` or `{"op":"analyse","request":{...}}`, answered by `{"ok":true,...}` or `{"ok":false,"error":"..."}` (section 14).
- CORBA IDL: module `FerForge` with the analysis interface `FairnessService`, in `idl/FerForge.idl`, the only copy of the contract (ADR 0017).
- HTTP: ranking, audit record pages, a WebSocket for live events.

## 7. Cost

A small cloud machine paid from student credit, with budget alerts and an automatic stop that removes billing from the project if real money is ever charged; Neon, Vercel, Tailscale and the Hedera testnet on free plans; AI calls capped by the server itself (F15).

## 8. Build order and verification

### 8.1 Walking skeleton first

The first build slice is a thin end-to-end path on real machines: one judge scores one team, signed, through RMI, recorded, pushed by JMS, shown on the projector. Nothing wider is built before it runs.

### 8.2 Slices

S0 foundations, S1 walking skeleton, S2 rounds, enrollment and grid, S3 outbox and catch-up, S4 presence and organizer console, S5 record, audit and backup, S6 ledger anchoring, S7 CORBA bridge and fairness, S8 AI helpers, S9 web gateway and public page, S10 security pass, S11 deployment, load and latency, S12 multi-machine tests, S14 documentation and video.

### 8.3 Definition of done (every slice)

Each requirement of the slice has a test that failed before and passes after; threat and failure rows are written and tested; tests pass; the mutation score of the slice's core classes is at least 70%; network slices run on at least two real machines; documents are updated; the other team member reviewed the change.

### 8.4 Machines

The cloud machine, two team laptops on the private network, a disposable clean Windows machine for the install test, containers running judge bots, and a phone browser. What each machine runs, what is measured and the pass criteria: [multi-machine-test-plan.md](multi-machine-test-plan.md).

## 9. Security

See [`threat-model.md`](threat-model.md). In short: signed scores, a hash chain and public anchors against tampering; enrollment codes and keys against impersonation; the server clock and monotonic deadlines against time tricks; allow-list deserialization filters on every RMI stream (the JDK's own allow-lists for the registry and the distributed garbage collector); internal ports never public; TLS on every link that leaves the private network (browsers, Neon, Hedera, Gemini). Inside the private network, RMI and JMS rely on WireGuard and have no TLS of their own yet (T12).

## 10. Peer-review mode (F21)

For the course's peer evaluation, reviewers grade other teams with the course's grading grid:

- only criteria a reviewer can see: subject /3, distributed technologies /10 (5 per technology), interface /3, code quality /2, project management /5 (commit history 2, README 2, teamwork 1), video quality /2 and architecture explanation /2; the interview, the peer-evaluation grade itself and the deadline point are not part of the form (the deadline point is filled in by the system); the excellence bonus /2 appears as optional boxes, each with a one-line justification;
- a comment per criterion is optional, but required for a score of 0, a full mark, or a score below half of the criterion's maximum;
- a final comment is required, in two parts, "What works" and "What to improve", each at least one full sentence; the AI may point out a vague or rude comment, never block or rewrite it;
- reviewers are anonymous to the team they review and visible to the teacher;
- labels are in English, with the grid's original French wording shown under each criterion.

How the server applies it (slice S2): the grid is the file `grids/peer-review-dar-2026.json`; each reviewer evaluates each team at most once per round and never their own team (F8); the deadline point is set per team by the organizer; each ticked bonus box counts 1 point, at most 2, our reading of a grid that gives the excellence bonus 2 points for three items; "one full sentence" is measured as at least 4 words and 20 characters, and a required comment as at least 3 words and 10 characters. The form lives on the public page (slice S9); the server checks every rule again, whatever the form checked.

## 11. Sensitive data

What each kind of data is, where it lives and how it is protected (ASVS v5.0.0-14.1.1, 14.1.2):

| Data | Where it lives | Who can read it | Protection | How long |
|---|---|---|---|---|
| A judge's or the organizer's private key | One file on their own laptop | Its owner | Owner-only file, replaced in one rename; never leaves the laptop, never shown or logged | The event |
| The organizer's bootstrap code | The organizer's secrets file and the cloud machine's settings | The organizer | Never in the repository, a log or a screen; the server keeps its SHA-256 fingerprint | Until the organizer has enrolled |
| Judges' one-time codes | Shown once, then an owner-only file on the organizer's laptop; the server keeps fingerprints | The organizer, then the judge given the code | Single use, an expiry, failed guesses limited per address | Until used or expired |
| The words of an evaluation (comments, final comment, bonus reasons) | The judge's outbox until the receipt (ADR 0014), then the server's feedback store (ADR 0012) | The judge, then the organizer; a team sees its own feedback without judge ids (slice S9) | Owner-only file on the laptop; never in the record or on the ledger, which hold only their fingerprint | Off the laptop at the receipt; on the server for the event |
| Marks and ticked bonus boxes | The record | Anyone who runs the audit | Signed by the judge, chained, anchored | The event and its audit |
| Judge ids | The record | Anyone who runs the audit | Pseudonyms chosen by the organizer; names never reach the server | The event |
| The off-site copy (record and comments) | Neon (PostgreSQL), one row per record and per score's comments, keyed by the event | The project's owner | TLS with the certificate checked; the address and password only in the machine's settings, never logged; codes are never in it (only their fingerprints); a restore checks everything before writing | The event, then deleted with the project |
| Presence (who is online, seconds since last seen, refused heartbeats) | The server's memory, sent every 2 seconds on the presence topic | The organizer's console, on the private network | Never written to the record; heartbeats are signed, so nobody can make an absent judge look present | Live only: empty after a restart |
| A web reviewer's private key | The reviewer's browser (IndexedDB), as a key no script can read out | Nobody; the page can only sign with it | Made in the browser, never sent (ADR 0018) | Until the browser's storage is cleared |
| The words of a web evaluation | The reviewer's browser until the receipt, then the server's feedback store | The reviewer, the organizer, then the team it is about | Deleted from the browser once the receipt is checked | In the browser until the receipt |
| Receipts | The judge's outbox | The judge | Signed by the server: the judge's proof | Kept |

## 12. When something fails

- **The network to the server breaks while a judge sends.** The signed evaluation waits in the judge's outbox and leaves when the network is back, with the same id, so the server counts it once (ADR 0014). The judge's window lists each evaluation with its state and warns in red while one waits near the close.
- **The server restarts.** It rebuilds its whole state from the record; an open round resumes with the time it had left, never more (S2). The judges' apps look the service up again through JNDI, and the server publishes the current ranking once at start.
- **The broker restarts, or the network to it breaks.** Screens reconnect by themselves (ActiveMQ's failover transport), say "reconnecting" with the age of what they show, and catch up from the broker's last ranking (ADR 0013).
- **A screen starts in the middle of a round.** The broker hands it the last ranking when it subscribes.
- **Neon is slow or down.** The copy runs after the receipts on its own thread, so judges never wait for it; it tries again, waiting up to 60 s, and catches up (S5).
- **The machine's disk is lost.** The restore rebuilds the record and the comments from Neon, checked, into a new folder; the receipt key comes from the organizer's laptop through the machine's settings, so the judges' apps accept the rebuilt server (S5).
- **A judge's laptop sleeps, or its heartbeats are lost.** UDP promises no delivery, so one lost heartbeat changes nothing: a judge shows "away" only after 6 seconds without one (three missed), with the seconds since the last one (S4).
- **The organizer's console loses the broker.** It reconnects like the screens, says so in its footer, and catches up from the broker's last presence picture and ranking (S4).
- **The fairness service or the bridge is down or slow.** Only the organizer's `fairness` command fails, with a plain reason; judges, rankings and the record do not use this path (S7).

## 13. Web gateway and public page (slice S9)

The gateway is the only part meant to face the internet. It holds no secret and no state that matters: everything it shows comes from the score server, and it can be restarted at any time.

```
 browser --HTTPS, WSS--> TLS proxy --HTTP--> web gateway --RMI--> score server (round, enroll, submit)
                                                 ^  ^----JMS----- ranking topic
                                                 |--- two files, read-only: the record, the comments
                                                 '--- Hedera testnet mirror node (public, read-only)
```

| Path | What it gives |
|---|---|
| `GET /api/ranking` | The latest ranking |
| `WebSocket /live?after=N` | "Live" or "reconnecting", every ranking after number N, then each new one |
| `GET /api/round` | The round, its teams, its grid, its nonce and the time left |
| `GET /api/audit` | The audit tool's check of the record, in numbers, and whether the ledger's anchors match |
| `GET /api/record?from=N&limit=M` | Public record pages, at most 100 entries |
| `POST /api/enroll` | Binds the browser's public key to a one-time code |
| `POST /api/evaluations` | Passes on a signed evaluation and returns the server's receipt |
| `POST /api/challenge`, `POST /api/feedback` | A team's own comments, after a signed one-time challenge |

- **Who a reviewer is:** a key made in the browser (ADR 0018). No cookie, no session, no password.
- **What is public:** a list of allowed fields per record type. Judge ids, own teams, public keys, code fingerprints, signatures and organizer commands never leave the gateway, so the public pages cannot be used to run the audit; an auditor gets the record file from the organizer.
- **What the gateway can read:** two files, never their folder, because the server's private receipt key is kept in that folder. Its container also runs under another user than the server's.
- **Limits** (threat model T64, T65, T69). Per address: 150 live connections, 3,000 reads, 120 actions and 5 wrong codes a minute. They leave room for a whole class behind the faculty's one address (N2). In all: 500 live connections, 8 wrong codes a minute, 8 calls to the server at once, each at most 5 seconds. A request holds at most 64 KiB.
- **The page** is plain HTML and TypeScript with the Tabler styles and the IBM Plex Sans font, all served from its own address: it loads nothing from anyone else. It is built into static files.
- **HTTPS** ends at a proxy in front of the gateway. The gateway reads the visitor's address from that proxy only.

## 14. Who reviews whom, and the fairness analysis (F9, F12, F13)

### 14.1 The plan of a round

The organizer may open a round with k reviewers per team. The server then plans who reviews whom, from the judges enrolled at that moment: each team gets exactly k reviewers, nobody gets their own team, and the work is spread evenly. Judges and teams must form one connected group, which means that any two judges are linked through teams they share. Without that link nobody can tell a harsh judge from a weak team (ADR 0009), so a plan that cannot be connected is refused and the round stays closed. The plan is part of the round's record. In a round without a plan every judge owes every team but their own, and the answer to `open-round` says whether that design is connected.

### 14.2 The path of an analysis

1. The organizer sends a signed `fairness` command over RMI; the engine checks the signature and the round.
2. Outside the engine's lock, the server builds the request from its record and sends it to the bridge over TCP.
3. The bridge (Java 8) turns it into the IDL structures and calls the Python service through CORBA.
4. The report comes back the same way. The server returns it with its SHA-256 fingerprint.

The request is made from the record alone, the random seed included (the first bits of the fingerprint of the round's last score). So the same record and the same software version give the same report.

### 14.3 What the report says

| Part | How it is computed |
|---|---|
| Raw ranking | The average total per team, as published |
| Adjusted ranking | Each total is modelled as team quality plus judge leniency plus noise, fitted on all totals by least squares; only for a connected design |
| Rank ranges and ties | 500 times, each team's evaluations are drawn again with replacement (bootstrap) and the ranking recomputed; the range covers 95% of the ranks; neighbours whose ranges overlap are shown as ties |
| Influence of a judge | The ranking is recomputed without each judge in turn |
| Agreement | Krippendorff's alpha per criterion: 1 is perfect agreement, 0 is chance. Below 0.667 is flagged as low, below 0.800 as tentative, the limits commonly used in social science |
| Analytics | Spread of marks per criterion, leniency with its 95% range, missing evaluations, time between one judge's evaluations (server clock; a judge's first one has no start time and is left out), share of resamples where a team keeps its rank |

The flags are: `design-not-connected`, `winner-uncertain`, `rankings-differ`, `judge-decides-winner`, `judge-out-of-line`, `low-agreement`, `tentative-agreement`, `few-evaluations`, `no-evaluations`, `missing-evaluations`. A flag is a reason to look, never a verdict. Rank ranges from few evaluations per team are rough: with 3 reviewers there is little to draw from.

### 14.4 The choice

Nothing above changes a score or a ranking. After the round closed, the organizer sends `choose-ranking` with raw or adjusted, the report's fingerprint and a reason. The server accepts it once per round, only for its own last analysis of the final scores, and writes it to the record. The audit checks that the organizer signed exactly that choice.

### 14.5 Limits

One analysis at a time; at most 200 teams, 300 judges, 20,000 evaluations, 64 criteria and 1,000 resamples. The 4 MiB line is reached first when every evaluation has many marks: with 8 criteria, at several thousand evaluations. The bridge accepts 4 connections, closes one that is idle for 30 s and stops waiting for Python after 60 s; the server connects within 5 s and waits 90 s for the whole answer.
