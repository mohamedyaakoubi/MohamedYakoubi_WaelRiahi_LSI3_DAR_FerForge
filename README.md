# Fer forgé

A distributed jury system for hackathons, project defences and peer reviews. Judges score teams from their own laptops, every screen shows the ranking a moment later, and nobody, the organizers included, can change or drop a score afterwards without the audit showing where.

Mini project of the course *Développement d'applications réparties* (LSI 3, Faculté des Sciences de Sfax, 2026-2027).

> Status: in progress. Running so far: the organizer creates an event from a grading grid, issues one-time codes and opens rounds; judges evaluate with that grid, signed, over RMI; the server applies the peer-review rules, records every change and pushes the ranking to the projector through JMS. When the network or the server stops, a judge's evaluations wait on the laptop and leave when it is back, and screens reconnect and catch up by themselves. Each judge's app sends a signed heartbeat over UDP, and the organizer's console shows who is here and what each judge still owes. Later slices add the audit tool, the ledger anchoring, the fairness service and the public page.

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

Details: [docs/design.md](docs/design.md) · decisions: [docs/adr/](docs/adr/) · security: [docs/threat-model.md](docs/threat-model.md) · tests: [docs/test-strategy.md](docs/test-strategy.md), [docs/multi-machine-test-plan.md](docs/multi-machine-test-plan.md)

## Build and test

You need JDK 25 (for example Eclipse Temurin 25). The Maven wrapper downloads the right Maven version.

```
./mvnw verify          # Windows: mvnw.cmd verify
```

This builds the nine modules and runs every test, including one test that starts the whole skeleton (registry, server, broker) in one JVM. Mutation testing, which checks that the tests catch planted faults, runs after an install:

```
./mvnw install
./mvnw -pl common,messaging,server,judge-app,audit-tool org.pitest:pitest-maven:mutationCoverage
```

| Module | What it is |
|---|---|
| `common` | Values sent over RMI, the remote interfaces, grids, canonical JSON, Ed25519 signatures, the deserialization allow-list |
| `messaging` | The live ranking and presence on JMS topics: publisher, reconnecting subscriber, event formats |
| `server` | The score server: enrollment, organizer commands, rounds, scoring and peer-review rules, the hash-chained record, RMI and JNDI, the embedded broker, presence over UDP |
| `organizer-app` | The organizer's command-line tool: event, codes, rounds, status, progress |
| `organizer-console` | The organizer's window (JavaFX): who is here, what each judge still owes, the round's controls |
| `corba-bridge` (own build, Java 8) | Turns the server's requests (JSON lines over TCP) into CORBA calls |
| `fairness` (Python) | The fairness analysis, served over CORBA; the contract is `idl/FerForge.idl` |
| `audit-tool` | Checks a copy of the record anyone may hold: the chain, the judges' and the organizer's signatures, the comments |
| `judge-app` | The judge's window (JavaFX), built from the round's grid; its outbox and its heartbeats |
| `projector-app` | The room's live ranking (JavaFX) |
| `desktop-ui` | The look shared by the three windows: AtlantaFX themes with our colours, status chips and a dark-theme switch. Its test checks every text colour against WCAG AA (4.5:1) in both themes. Start a window with `FERFORGE_THEME=dark` for the dark theme; the projector stays light |
| `judge-bot` | A judge without a window, for delay measurements and load tests |
| `gateway` | The web gateway: HTTP and WebSocket for the public page, with its limits and checks |
| `load-test` | Many judges and web viewers at once, with the delays they see ([docs/load-test.md](docs/load-test.md)) |

The folder `web` is the public page (TypeScript): live ranking, audit status, peer-review form.

The folder `grids` holds grading grids (the course's peer-review grid, with the teacher's wording, and a hackathon jury grid); the folder `events` holds sample events that use them.

## Run it on one computer

1. Start the server with a bootstrap code for the organizer. Make one of at least 24 letters; it is used once, to bind the organizer's key:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar server/target/ferforge-server.jar
   ```

   It prints the ports it listens on and the fingerprint of its receipt key. Its record, the comments and the key are kept in the folder `data`.

2. As the organizer, bind your key, create the event, issue codes and open a round:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar organizer-app/target/ferforge-organizer.jar enroll
   java -jar organizer-app/target/ferforge-organizer.jar create-event events/demo-peer-review.json
   java -jar organizer-app/target/ferforge-organizer.jar issue-codes codes.csv rev-1:team-01 rev-2:team-02 judge-1
   java -jar organizer-app/target/ferforge-organizer.jar open-round R1 3600
   ```

   The codes go to `codes.csv` only, never to the screen; give each judge their own. `rev-1:team-01` means that reviewer belongs to team-01 and can never evaluate it.

3. Open the projector: `./mvnw -pl projector-app javafx:run`. Started in the middle of a round, it shows the current ranking at once. If the server or the network stops, its footer says since when it is reconnecting and how old the ranking on screen is, and it comes back by itself.

4. Open the judge app: `./mvnw -pl judge-app javafx:run`. Press **Connect**, type your code, press **Enroll**, pick a team, fill in the form and press **Sign and send**. The form follows the grid: a comment becomes required for a mark of 0, the full mark or below half, and a peer-review grid asks for a final comment in two parts. **Sign and send** first saves the signed evaluation on your laptop (an outbox), then sends it. The list under the form shows each evaluation of the round: waiting, received (with its record entry, receipt verified) or refused, with the reason. If the network or the server stops, the evaluations wait and leave by themselves when it is back; a red line warns while one still waits near the close. The server's key is pinned when you enroll, and a server with another key is refused. The projector updates as soon as the server has an evaluation. Once enrolled, the app sends a heartbeat every 2 seconds, signed with your key, so the organizer sees you are here.

5. Open the organizer's console: `./mvnw -pl organizer-console javafx:run`. Press **Connect**; the first time, type the bootstrap code and press **Enroll** (it uses the same key file as the command-line tool, so a key bound with the tool works here too). The table lists every judge: "here", "away, last seen N s ago" (no heartbeat for 6 seconds) or "never seen", with the evaluations done out of those owed in the current round. Under it, the heartbeats the server refused, by reason. The buttons open, extend (with a reason, written to the record) and close a round, mark a team late or on time, and issue a code into a file you choose; the code is never shown. The footer says whether the screen is live or since when it is reconnecting.

6. Or let the bot evaluate every team and measure the delays:

   ```
   FERFORGE_HOST=localhost FERFORGE_ENROLL_CODE="the judge's code" java -jar judge-bot/target/ferforge-judge-bot.jar
   ```

   With `FERFORGE_OUTBOX_DIR` set to a folder, the bot sends through the judge app's outbox instead, and writes when each evaluation was made, when the server answered and how many tries it took: run it while the server restarts to see the outbox at work. In both modes the bot sends a heartbeat every 2 seconds from enrollment to the end, like the judge app; `FERFORGE_STAY_S` keeps it going that many seconds after the evaluations, to watch it on the console.

   The bot also reads its code from a file named by `FERFORGE_ENROLL_CODE_FILE`, which is how containers get it (a variable shows in `docker inspect`).

To use another computer, set `FERFORGE_HOST` to the server's address before starting the organizer tool, the console, the judge app, the projector or the bot.

### Windows app folders (no Java needed on the PC)

The judge app, the organizer console and the projector can be handed out as Windows app folders. Each folder holds its `.exe` launcher and its own Java runtime, made by `jlink` with only the modules the apps use, so the PC needs no Java. They are app folders in zip files, not `.msi` installers: an `.msi` needs the WiX tools, and a zip needs nothing to open. Each zip is about 45 MB.

To build them, on Windows, with JDK 25, Docker (the Maven build runs in a container, like CI) and Python 3:

```
pwsh -File packaging\windows\build-apps.ps1 -Jdk "C:\path\to\jdk-25"
```

The script builds the modules with the Windows JavaFX jars, makes one runtime, runs `jpackage` for each app, and writes everything to `out\installers`: the app folders in `apps`, one zip per app, `SHA256SUMS.txt` and `clean-pc.wsb`. Before any zip is made, `packaging\windows\check_package.py` checks every file: no codes file, key, `.env`, `.git` or `.ferforge` folder, no test classes, nothing shaped like a one-time code, and each launcher passes exactly the deserialization filter of `pom.xml` (threat model T96 to T99). Its tests: `python -m unittest discover -s packaging/windows -p "test_*.py"`.

For a classmate: unzip, then double-click `FerForgeJudge.exe`. The app is not signed with a paid certificate, so Windows SmartScreen may warn on the first start ("More info", then "Run anyway"). Check the zip first: `Get-FileHash FerForgeJudge.zip -Algorithm SHA256` must equal its line in `SHA256SUMS.txt`. Each folder carries a `README-FIRST.txt` with these steps.

**Clean-PC test.** With Windows Sandbox turned on (Windows Pro, Enterprise or Education; "Turn Windows features on or off", "Windows Sandbox", needs administrator rights once), open `out\installers\clean-pc.wsb`. The sandbox is a fresh Windows with no Java; it sees only the app folders, read-only, and starts the judge app. Closing it deletes everything in it.

### Judge bots in containers

Each bot container is one more judge machine: its own address, its own one-time code, its own signed evaluations and heartbeats.

```
./mvnw -pl judge-bot -am package
docker build -f deploy/judge-bot.Dockerfile -t ferforge-judge-bot .
python deploy/bots/run_bots.py --server SERVER-ADDRESS --codes codes.csv --bots 10
```

The codes file is the one the organizer tool writes. The runner never prints a code: each one goes to its container as a read-only file, deleted at the end, and the runner then searches every bot's output for every code. It has no default server address, refuses more bots than codes or more than 30 (`--max` raises it), and warns above 10 bots on one PC, because they share one address and the server takes at most 5 heartbeats a second from one address. Its tests: `python -m unittest discover -s deploy/bots -p "test_*.py"`.

To try it with no other machine, `python deploy/bots/local_run.py --bots 10` starts a server container, the organizer tool in a container and the bots on a private Docker network, prints the organizer's status and progress, and removes everything at the end. The plan for the run across real machines is in [docs/multi-machine-test-plan.md](docs/multi-machine-test-plan.md).

### The public page, on one computer

The page needs Node.js 22.12 or later to build. The gateway then serves it next to its own answers:

```
cd web && npm ci --ignore-scripts && npm test && npm run build && cd ..
FERFORGE_ALLOWED_ORIGINS=http://localhost:8080 FERFORGE_WEB_DIR=web/dist java -jar gateway/target/ferforge-gateway.jar
```

Open `http://localhost:8080`. The ranking follows the round live; **Audit status** shows the check of the record and its public pages; under **Peer review** a reviewer types a one-time code from `issue-codes`, fills in the form and sends it, signed in the browser (Chrome or Edge 137, Firefox 129, Safari 17, or later). Once the round is closed, reviewers can read the comments about their own team there.

| Variable | Default | Meaning |
|---|---|---|
| `FERFORGE_ALLOWED_ORIGINS` | none, required | The addresses of the pages that may use the gateway, separated by commas |
| `FERFORGE_GATEWAY_HOST`, `FERFORGE_GATEWAY_PORT` | `127.0.0.1`, `8080` | Where the gateway listens (plain HTTP; a proxy in front adds HTTPS) |
| `FERFORGE_HOST`, `FERFORGE_RMI_PORT`, `FERFORGE_BROKER_PORT` | `localhost`, `1099`, `61616` | The score server |
| `FERFORGE_RECORD_FILE`, `FERFORGE_COMMENTS_FILE` | `data/journal.jsonl`, `data/feedback.jsonl` | The two files the gateway reads |
| `FERFORGE_TRUSTED_PROXIES` | none | IP addresses of the proxies whose `X-Forwarded-For` is believed |
| `FERFORGE_WEB_DIR` | none | The built page, when the gateway serves it itself |
| `FERFORGE_HEDERA_TOPIC`, `FERFORGE_ANCHOR_EVENT` | none | The anchor topic and the event's name in it (the server's data folder name), to compare the record with the ledger |

### Organizer commands

| Command | What it does |
|---|---|
| `enroll` | Binds the organizer's key, once, with the bootstrap code from `FERFORGE_ORGANIZER_CODE` |
| `create-event FILE` | Creates the event: id, title, teams (each on time or late) and the grid |
| `issue-codes CSV [--hours N] JUDGE[:OWN-TEAM]...` | One-time codes, written to the CSV file; valid 24 hours unless `--hours` says otherwise |
| `revoke-code JUDGE` | Cancels an unused code |
| `set-on-time TEAM true\|false` | Whether a team submitted on time (the grid's deadline point) |
| `open-round ROUND SECONDS [--reviewers K] [TEAM...]` | Opens a round for all teams or the ones listed; one round at a time. With `--reviewers K`, plans K reviewers per team and refuses any other evaluation |
| `extend-round ROUND SECONDS REASON...` | Gives a round more time; the reason is written to the record |
| `close-round ROUND` | Closes a round before its time is up |
| `plan K [TEAM...]` | Shows who would review whom with K reviewers per team; writes nothing |
| `fairness ROUND REPORT.json` | Runs the fairness analysis: shows its flags, writes the full report to the file; changes nothing |
| `choose-ranking ROUND raw\|adjusted FINGERPRINT REASON...` | After the close, records which ranking counts, citing the report's fingerprint; once per round |
| `status` | Event, codes, judges, round, time left, evaluations done and missing |
| `progress` | For each judge, the evaluations done out of those owed in the current round (a reviewer's own team is not owed) |

Every command is signed with the organizer's key (kept in `~/.ferforge/organizer.properties`) and numbered; the server accepts a number only once.

### The fairness service and the CORBA bridge

The analysis runs in two more programs: a Python service (omniORBpy) and a small Java 8 program that calls it through CORBA. They are optional: without them only the `fairness` command is off. You need Docker only:

```
docker build -f deploy/fairness.Dockerfile -t ferforge-fairness .
docker run --rm -v "$PWD:/w" -v ferforge-m2:/root/.m2 -w /w/corba-bridge maven:3.9-eclipse-temurin-8 mvn -B -ntp package
docker build -f deploy/bridge.Dockerfile -t ferforge-bridge .
docker network create ferforge-analysis
docker run -d --name fairness --network ferforge-analysis ferforge-fairness
docker run -d --name bridge --network ferforge-analysis -p 127.0.0.1:7070:7070 ferforge-bridge
```

Then start the score server with `FERFORGE_BRIDGE=localhost:7070`. The first image takes several minutes: it builds omniORB from source.

Tests: `sh corba-bridge/integration-test.sh` builds everything and runs the whole chain, from a signed command to Python and back. The Python tests alone:

```
docker build -f deploy/fairness.Dockerfile --target test -t ferforge-fairness-test .
docker run --rm ferforge-fairness-test python -m pytest -q fairness/tests
```

### Audit the record

Anyone with a copy of the record can check it, with no secret and no server:

```
java -jar audit-tool/target/ferforge-audit.jar data/journal.jsonl [data/feedback.jsonl]
```

It recomputes every fingerprint and stops at the first record that does not match, checks each score against the key its judge enrolled with and each organizer action against the organizer's key, and, with the comments file, each comment against the fingerprint its judge signed. It ends with `problems: none` and exit code 0, or lists the problems and exits with 1.

With `--anchors TOPIC --event NAME` it also reads the event's anchors on the Hedera testnet through the public mirror node and compares each one with the record: a record changed or removed after an anchor shows up, with the ledger's time. The server posts an anchor (the event's name, a record position and its fingerprint, nothing else) every 10 seconds while the record grows and at once when a round opens, is extended or closes (ADR 0016).

### Restore after a lost disk

The server copies the record and the comments to Neon after each receipt. To rebuild an event's files from that copy into an empty folder:

```
FERFORGE_OFFSITE_URL=... FERFORGE_OFFSITE_EVENT=s5-demo java -cp server/target/ferforge-server.jar tn.fss.ferforge.server.offsite.RestoreCli data/restored
```

It checks the whole chain and every comment before writing anything, never writes into a folder that already holds a record, and prints how many records it restored and the head fingerprint, to compare with the audit of the last copy you trust. Start the server on that folder with the same receipt key, kept outside the disk, and the judges' apps accept it.

### Server settings

| Variable | Default | Meaning |
|---|---|---|
| `FERFORGE_ORGANIZER_CODE` | none, required | The organizer's one-time bootstrap code, 24 letters or more; only its fingerprint is kept, it is never logged |
| `FERFORGE_DATA` | `data` | Folder of the record, the comments and the receipt key |
| `FERFORGE_RMI_PORT` | `1099` | RMI registry |
| `FERFORGE_OBJECT_PORT` | `1100` | The remote services |
| `FERFORGE_BROKER_BIND` | `tcp://0.0.0.0:61616` | The JMS broker |
| `FERFORGE_PRESENCE_BIND` | `0.0.0.0:9876` | The UDP port of the judges' heartbeats |
| `FERFORGE_OFFSITE_URL` | none (copy off) | The off-site copy's PostgreSQL address (Neon), `postgresql://user:password@host/database`; a secret, never logged; TLS with the certificate checked |
| `FERFORGE_OFFSITE_EVENT` | the data folder's name | The name of this event's rows in the copy |
| `FERFORGE_HEDERA_OPERATOR_ID`, `FERFORGE_HEDERA_OPERATOR_KEY`, `FERFORGE_HEDERA_TOPIC`, `FERFORGE_HEDERA_SUBMIT_KEY` | none (anchors off) | The Hedera testnet account that pays, its key (DER), the anchor topic and its submit key (DER); all four or none; the keys are secrets, never logged. Create the topic once with `tn.fss.ferforge.server.anchor.AnchorTopicCli` |
| `FERFORGE_AI_PROJECT` | none (AI helpers off) | The Google Cloud project that pays for the AI helpers; the server signs in with the machine's own service account, so there is no key to store |
| `FERFORGE_AI_TOTAL_USD`, `FERFORGE_AI_DAY_USD`, `FERFORGE_AI_JUDGE_USD`, `FERFORGE_AI_ORGANIZER_USD` | 30, 5, 0.75, 3 | Spending caps in dollars: for all calls, for one day (UTC), for each judge, for the organizer. A call whose worst case would pass a cap is not made |
| `FERFORGE_BRIDGE` | none (fairness analysis off) | The CORBA bridge, `host:port` |
| `FERFORGE_RMI_HOSTNAME` | chosen by Java | The address written into RMI stubs, which clients call back; on the cloud machine, its private-network address |

## Deployment

The server runs as a container on one cloud machine ([deploy/server.Dockerfile](deploy/server.Dockerfile), [deploy/vm-startup.sh](deploy/vm-startup.sh)). Its RMI, JMS and presence (UDP) ports are published on a private network (Tailscale) only and never face the internet; the machine itself has no SSH or RDP access from the internet. The server container runs with a read-only root file system, no Linux capability, memory and process limits, a health check and rotated logs. RMI and JMS rely on the private network's WireGuard encryption instead of TLS of their own ([ADR 0020](docs/adr/0020-the-private-network-carries-rmi-and-jms-without-tls.md)). Load and delay results: [docs/load-test.md](docs/load-test.md).

## Team

| Member | Main areas |
|---|---|
| Mohamed Yakoubi | Score server (RMI, JNDI), signatures and record, ledger anchoring, judge and organizer apps, AI helpers, deployment |
| Wael Riahi | Messaging (JMS), presence (UDP), web gateway and public page, projector, judge bots, CORBA bridge, fairness analysis |
