<p align="center">
  <img src="docs/images/wrought-iron-gate.jpg" width="720" alt="A black wrought-iron gate with scrolls, rosettes and two urn shapes, set between red brick pillars, in front of a white church wall and a blue sky">
</p>

# Fer forgé

A distributed jury system for hackathons and class peer reviews. Judges score teams from their own laptops, every screen shows the new ranking a moment later, and nobody, the organizers included, can change or drop a score afterwards without the audit showing it.

"Fer forgé" is French for wrought iron.

- Live page: https://ferforge.mohamedyaakoubi.com
- Repository: https://github.com/mohamedyaakoubi/MohamedYakoubi_WaelRiahi_LSI3_DAR_FerForge

Mini project of the course *Développement d'applications réparties* (distributed applications), LSI 3, Faculté des Sciences de Sfax, 2026-2027.

## Contents

1. [What it does](#what-it-does)
2. [Who uses what](#who-uses-what)
3. [Using it for a real event](#using-it-for-a-real-event)
4. [Architecture](#architecture)
5. [Build and run it yourself](#build-and-run-it-yourself)
6. [Security in short](#security-in-short)
7. [Testing in short](#testing-in-short)
8. [Project management](#project-management)
9. [Team](#team)
10. [Credits](#credits)

## What it does

The behaviour that comes first: **a signed score reaches every screen within moments, and it cannot be changed afterwards without the audit showing it.**

- **Signed scores.** Each judge's app makes its own key pair. Every evaluation is signed with the judge's private key (Ed25519, a digital signature method), so nobody can send a score in a judge's name.
- **A record that shows changes.** The server appends each accepted score to a record in which every entry holds the fingerprint (hash) of the entry before it, a "hash chain". Changing or removing one entry breaks every fingerprint after it.
- **Public fingerprints.** Every 10 seconds while the record grows, and at once when a round opens, is extended or closes, the server posts the record's latest fingerprint to the Hedera testnet, a public ledger. Only the fingerprint goes there, never a score or a name. A record rewritten after that moment no longer matches the ledger.
- **Live ranking.** The new ranking is pushed to the room's projector, the organizer's console and the public web page. From a laptop in Tunisia to the cloud machine in Milan, one judge's score reached the ranking in 124 ms at the median and 430 ms at the 95th percentile ([docs/load-test.md](docs/load-test.md), section 6).
- **The server's clock decides.** Deadlines are measured on the server, never on a judge's laptop.
- **Nothing lost when the network stops.** A judge's evaluations wait on the laptop and leave by themselves when the server is back.
- **Who is here.** Each judge's app sends a signed heartbeat every 2 seconds, so the organizer sees who is online and what each judge still owes.
- **A fairness check.** A separate analysis looks for harsh or lenient judges and for close rankings. It only raises flags: the organizer decides which ranking counts, with a reason, and that choice is recorded.
- **Capped AI advice.** An AI model (Gemini 3.8 Flash on Google's Vertex AI) may point out a comment that disagrees with its score, draft a summary of a team's comments, or explain the fairness results in plain words. It never changes a score, a ranking or a fairness flag. Its spending is capped inside our own server.

## Who uses what

| Person | Tool | What they do |
|---|---|---|
| Organizer | Organizer console (desktop window) | Creates the event, gives out one-time codes, opens and closes rounds, watches who is here, runs the fairness analysis, chooses the final ranking |
| Judge (hackathon jury) | Judge app (desktop window) | Scores teams with the event's grid, signed and sent from the laptop |
| Peer reviewer (classmate) | Public web page, "Peer review" | Scores other teams with the teacher's grid, signed in the browser; after the round, reads the comments about their own team |
| Everyone in the room | Projector app | The live ranking on the big screen |
| Viewers | Public web page, "Live ranking" and "Audit status" | Follow the ranking, and see whether the record checks out against the public ledger |
| Anyone with a copy of the record | Audit tool (command line) | Checks every fingerprint and signature, with no secret and no server |

## Using it for a real event

This part is for an organizer who is not a programmer. You need the organizer console, the address of the server, and the **bootstrap code**: a one-time code chosen by whoever started the server, used once to tie your console to the organizer role.

### Organizer: the console

**First time only.**

1. Start the organizer console, type the server's address and press **Connect**.
2. Type the bootstrap code and press **Enroll as organizer**. Your console makes a private key and the server binds the organizer role to it. The code cannot be used again. Your key stays in a file in your user folder (`.ferforge`); keep it, it is your organizer identity.

The console has four tabs. Work through them in order.

**Tab "1. Event"**

1. Type the event's title.
2. Pick the grading grid from the list:
   - "Course peer review (DAR grid of the teacher)": the teacher's grid for this course, criterion by criterion, with the teacher's French wording under each English label.
   - "Hackathon jury": a grid for a jury of judges.
3. Type the teams, one per line.
4. Press **Create the event**. The teams get the ids `team-01`, `team-02` and so on, in the order you typed them.

**Tab "2. Codes"**

Each reviewer or judge needs a one-time code to enroll.

1. Fill the list of reviewers, one per line, as `id, own team` (for example `rev-01, team-03`). A reviewer can never evaluate their own team. A judge of a hackathon jury has no team: give the id only.
2. For a peer review, the helper fills the list for you: type the number of **Reviewers per team** and press **Fill the list**.
3. Set **Codes valid for (hours)**.
4. Press **Issue the codes to a file...** and choose where to save the file. The codes are written to that file only and are never shown on screen. Give each person their own code, privately.
5. If a code was given to the wrong person, select it and press **Cancel the code** before it is used.

**Tab "3. Round"**

A round is the time window in which evaluations are accepted.

1. Type a round id (for example `R1`) and its length, in minutes, hours or days (up to 30 days).
2. Optional: type the number of reviewers per team. The server then plans who reviews whom: each team gets exactly that number of reviewers, nobody gets their own team, and the work is spread evenly. Without it, every reviewer owes every team except their own.
3. Press **Open**. The judges' apps and the web form show the form at once.
4. If people need more time, use **Extend** with a reason. The reason is written to the record.
5. Mark a team **late** or **on time**. In the course grid this sets the deadline point.
6. Press **Close** to end the round early. Otherwise it closes by itself when its time is up, by the server's clock.

**Tab "4. Results"**

1. Press **Run the fairness analysis**. It looks at all the scores of the round and raises flags, for example a judge much harsher than the others, or two teams whose order is not certain. It changes nothing.
2. Press **Save the report** to keep the full analysis as a file.
3. Choose the ranking that counts: the **raw** ranking (plain averages) or the **adjusted** ranking (corrected for harsh and lenient judges). Give a reason. The choice is recorded once per round, with the fingerprint of the report it is based on.
4. Optional: ask for the **AI summary**, which explains the analysis in plain words. Its numbers are copied from the analysis, not made up by the model.
5. Optional: for each team, ask for a **draft of the comment summary**. Every sentence of the draft links to the comment it came from. Read it, then **approve** it. A team sees the summary only after you approve it.

The console also shows who is here (from the heartbeats) and how many evaluations each judge has done out of those owed in the current round.

### Judge: the desktop app

1. Start the judge app, type the server's address and press **Connect**.
2. Type your one-time code and press **Enroll**. Your app makes your key pair, and from then on it also remembers the server's key: a server with another key is refused.
3. Pick a team, fill in the form and press **Sign and send**.
4. The list under the form shows each evaluation of the round:
   - **Received**: the server recorded it; the line shows its record entry and that its receipt was verified.
   - **Waiting**: saved on your laptop, not sent yet (for example the network is down). It leaves by itself when the server is back. A red line warns you if one still waits near the close of the round.
   - **Refused**: the server said no, with the reason (for example the round is closed, or this team was already evaluated).
   - **Not verified**: the server's answer could not be checked. Tell the organizer.

The form follows the grid. A comment becomes required for a mark of 0, a full mark, or a mark below half the criterion's maximum.

### Peer reviewer: the web page

1. Open the live page and go to **Peer review**.
2. Type the one-time code the organizer gave you and press **Enroll this browser**. Your browser makes a private key that never leaves it.
3. Choose a team (never your own) and fill in the form:
   - a score for each criterion of the teacher's grid, with the teacher's exact French wording under each one;
   - a comment is optional, but required for a score of 0, a full mark, or a score below half the criterion's maximum;
   - the final comment is required, in two parts: **What works** and **What to improve**, each at least one real sentence;
   - the excellence bonus boxes are optional, each with a one-line justification.
4. Press **Sign and send**. Your evaluations are also saved in your browser; sending one again uses the same signature, and the server counts it once.
5. After the round is closed, the same page shows the comments about your own team, without reviewer names. Reviewers are anonymous to the team they review; the teacher can see who wrote what.

Supported browsers: Chrome or Edge 137, Firefox 129, Safari 17, or later.

### Viewers

- **Live ranking** follows the round as it happens. Teams with the same score share a rank.
- **Audit status** shows the result of checking the record: whether the hash chain holds and whether it matches the fingerprints on the Hedera testnet.

## Architecture

```
judge app ---RMI---> score server ---JMS---> projector, organizer console, web gateway ---WebSocket---> public page
judge app ---UDP heartbeats---> score server
score server ---TCP---> CORBA bridge (Java 8) ---CORBA---> fairness service (Python)
score server ---HTTPS---> Hedera testnet (fingerprints), Neon (off-site copy), Vertex AI (capped advice)
```

| Course technology | Its job here |
|---|---|
| RMI and its registry | Commands: enroll, submit a score, the organizer's signed commands (events, codes, rounds) |
| JNDI | Looking up the score server and the message broker by name |
| JMS (ActiveMQ) | Live events to every screen: the ranking and who is here |
| UDP sockets | Presence heartbeats every 2 seconds, signed with the judge's key |
| TCP sockets | Link between the score server and the CORBA bridge (JSON lines) |
| CORBA | Java to Python calls for the fairness analysis; the contract is `idl/FerForge.idl` |
| WebSocket | The ranking pushed from the web gateway to browsers |

The servers run as containers on one cloud machine. RMI, JMS and the UDP port are reachable only on a private network (Tailscale) and never face the internet. The public page and the web gateway are the only public parts.

More detail: [docs/design.md](docs/design.md) (requirements, components, network, record, time) and the decision records in [docs/adr/](docs/adr/).

### Modules

| Module | What it is |
|---|---|
| `common` | Values sent over RMI, the remote interfaces, grids, canonical JSON, Ed25519 signatures, the deserialization allow-list |
| `messaging` | The live ranking and presence on JMS topics: publisher, reconnecting subscriber, event formats |
| `server` | The score server: enrollment, organizer commands, rounds, scoring and peer-review rules, the hash-chained record, RMI and JNDI, the embedded broker, presence over UDP, ledger anchors, the metered AI helpers |
| `organizer-app` | The organizer's command-line tool (the same commands as the console) |
| `organizer-console` | The organizer's window (JavaFX) |
| `judge-app` | The judge's window (JavaFX), built from the round's grid; its outbox and its heartbeats |
| `projector-app` | The room's live ranking (JavaFX) |
| `desktop-ui` | The look shared by the three windows: AtlantaFX themes with our colours, status chips and a dark-theme switch. Its test checks every text colour against WCAG AAA (7:1 contrast) in both themes. Start a window with `FERFORGE_THEME=dark` for the dark theme; the projector stays light |
| `audit-tool` | Checks a copy of the record: the chain, the judges' and the organizer's signatures, the comments, and optionally the Hedera anchors |
| `gateway` | The web gateway: HTTP and WebSocket for the public page, with its limits and checks |
| `judge-bot` | A judge without a window, for delay measurements and tests |
| `load-test` | Many judges and web viewers at once, with the delays they see |
| `corba-bridge` (own build, Java 8) | Turns the server's requests (JSON lines over TCP) into CORBA calls |
| `fairness` (Python) | The fairness analysis, served over CORBA (omniORBpy) |
| `web` (TypeScript) | The public page: live ranking, audit status, peer-review form |

The folder `grids` holds the grading grids (the course's peer-review grid with the teacher's wording, and a hackathon jury grid); the folder `events` holds sample events that use them.

## Build and run it yourself

### Build and test

You need JDK 25 (for example Eclipse Temurin 25). The Maven wrapper downloads the right Maven version.

```
./mvnw verify          # Windows: mvnw.cmd verify
```

This builds the twelve Maven modules and runs every test, including one test that starts the whole skeleton (registry, server, broker) in one JVM. Mutation testing, which checks that the tests catch planted faults, runs after an install:

```
./mvnw install
./mvnw -pl common,messaging,server,judge-app,audit-tool,gateway org.pitest:pitest-maven:mutationCoverage
```

### Run it on one computer

1. Start the server with a bootstrap code for the organizer. Make one of at least 24 letters; it is used once, to bind the organizer's key:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar server/target/ferforge-server.jar
   ```

   It prints the ports it listens on and the fingerprint of its receipt key. Its record, the comments and the key are kept in the folder `data`.

2. Open the organizer's console: `./mvnw -pl organizer-console javafx:run`, and follow [the organizer guide](#organizer-the-console) above. Or use the command-line tool:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar organizer-app/target/ferforge-organizer.jar enroll
   java -jar organizer-app/target/ferforge-organizer.jar create-event events/demo-peer-review.json
   java -jar organizer-app/target/ferforge-organizer.jar issue-codes codes.csv rev-1:team-01 rev-2:team-02 judge-1
   java -jar organizer-app/target/ferforge-organizer.jar open-round R1 3600
   ```

   The codes go to `codes.csv` only, never to the screen. `rev-1:team-01` means that reviewer belongs to team-01 and can never evaluate it. The console and the tool share the same key file, so a key bound with one works in the other.

3. Open the projector: `./mvnw -pl projector-app javafx:run`. Started in the middle of a round, it shows the current ranking at once. If the server or the network stops, its footer says since when it is reconnecting and how old the ranking on screen is, and it comes back by itself.

4. Open the judge app: `./mvnw -pl judge-app javafx:run`, and follow [the judge guide](#judge-the-desktop-app) above.

5. Or let the bot evaluate every team and measure the delays:

   ```
   FERFORGE_HOST=localhost FERFORGE_ENROLL_CODE="the judge's code" java -jar judge-bot/target/ferforge-judge-bot.jar
   ```

   With `FERFORGE_OUTBOX_DIR` set to a folder, the bot sends through the judge app's outbox instead, and writes when each evaluation was made, when the server answered and how many tries it took: run it while the server restarts to see the outbox at work. In both modes the bot sends a heartbeat every 2 seconds, like the judge app; `FERFORGE_STAY_S` keeps it going that many seconds after the evaluations. The bot also reads its code from a file named by `FERFORGE_ENROLL_CODE_FILE`, which is how containers get it (a variable shows in `docker inspect`).

To use another computer, set `FERFORGE_HOST` to the server's address before starting the organizer tool, the console, the judge app, the projector or the bot.

### Organizer commands (command-line tool)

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
| `status` | Event, codes, judges, round, time left, evaluations done and missing |
| `progress` | For each judge, the evaluations done out of those owed in the current round (a reviewer's own team is not owed) |
| `fairness ROUND REPORT.json` | Runs the fairness analysis: shows its flags, writes the full report to the file; changes nothing |
| `choose-ranking ROUND raw\|adjusted FINGERPRINT REASON...` | After the close, records which ranking counts, citing the report's fingerprint; once per round |
| `summary ROUND` | An AI summary of the last fairness analysis, in plain words |
| `digest ROUND TEAM` | An AI draft of the summary of a team's comments |
| `approve-digest ROUND TEAM DIGEST-FINGERPRINT` | Approves that draft, so the team can read it |

Every command is signed with the organizer's key (kept in `~/.ferforge/organizer.properties`) and numbered; the server accepts a number only once.

### The public page, on one computer

The page needs Node.js 22.12 or later to build. The gateway then serves it next to its own answers:

```
cd web && npm ci --ignore-scripts && npm test && npm run build && cd ..
FERFORGE_ALLOWED_ORIGINS=http://localhost:8080 FERFORGE_WEB_DIR=web/dist java -jar gateway/target/ferforge-gateway.jar
```

Open `http://localhost:8080`. Under **Peer review**, use a code issued by the organizer.

| Variable | Default | Meaning |
|---|---|---|
| `FERFORGE_ALLOWED_ORIGINS` | none, required | The addresses of the pages that may use the gateway, separated by commas |
| `FERFORGE_GATEWAY_HOST`, `FERFORGE_GATEWAY_PORT` | `127.0.0.1`, `8080` | Where the gateway listens (plain HTTP; a proxy in front adds HTTPS) |
| `FERFORGE_HOST`, `FERFORGE_RMI_PORT`, `FERFORGE_BROKER_PORT` | `localhost`, `1099`, `61616` | The score server |
| `FERFORGE_RECORD_FILE`, `FERFORGE_COMMENTS_FILE` | `data/journal.jsonl`, `data/feedback.jsonl` | The two files the gateway reads |
| `FERFORGE_TRUSTED_PROXIES` | none | IP addresses of the proxies whose `X-Forwarded-For` is believed |
| `FERFORGE_WEB_DIR` | none | The built page, when the gateway serves it itself |
| `FERFORGE_HEDERA_TOPIC`, `FERFORGE_ANCHOR_EVENT` | none | The anchor topic and the event's name in it (the server's data folder name), to compare the record with the ledger |

### The fairness service and the CORBA bridge

The analysis runs in two more programs: a Python service (omniORBpy) and a small Java 8 program that calls it through CORBA. They are optional: without them only the fairness analysis is off. You need Docker only:

```
docker build -f deploy/fairness.Dockerfile -t ferforge-fairness .
docker run --rm -v "$PWD:/w" -v ferforge-m2:/root/.m2 -w /w/corba-bridge maven:3.9-eclipse-temurin-8 mvn -B -ntp package
docker build -f deploy/bridge.Dockerfile -t ferforge-bridge .
docker network create ferforge-analysis
docker run -d --name fairness --network ferforge-analysis ferforge-fairness
docker run -d --name bridge --network ferforge-analysis -p 127.0.0.1:7070:7070 ferforge-bridge
```

Then start the score server with `FERFORGE_BRIDGE=localhost:7070`. The first image takes a while to build: it compiles omniORB from source.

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

It recomputes every fingerprint and stops at the first entry that does not match, checks each score against the key its judge enrolled with and each organizer action against the organizer's key, and, with the comments file, each comment against the fingerprint its judge signed. It ends with `problems: none` and exit code 0, or lists the problems and exits with 1.

With `--anchors TOPIC --event NAME` it also reads the event's anchors on the Hedera testnet through the public mirror node and compares each one with the record: a record changed or removed after an anchor shows up, with the ledger's time ([ADR 0016](docs/adr/0016-anchors-on-the-hedera-testnet.md)).

### Restore after a lost disk

The server copies the record and the comments to Neon (a hosted PostgreSQL database) after each receipt. To rebuild an event's files from that copy into an empty folder:

```
FERFORGE_OFFSITE_URL=... FERFORGE_OFFSITE_EVENT=s5-demo java -cp server/target/ferforge-server.jar tn.fss.ferforge.server.offsite.RestoreCli data/restored
```

It checks the whole chain and every comment before writing anything, never writes into a folder that already holds a record, and prints how many entries it restored and the head fingerprint, to compare with the audit of the last copy you trust. Start the server on that folder with the same receipt key, kept outside the disk, and the judges' apps accept it.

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

### Deployment

The server runs as a container on one cloud machine ([deploy/server.Dockerfile](deploy/server.Dockerfile), [deploy/vm-startup.sh](deploy/vm-startup.sh)). Its RMI, JMS and presence (UDP) ports are published on the private network (Tailscale) only; the machine itself has no SSH or RDP access from the internet. The server container runs with a read-only root file system, no Linux capability, memory and process limits, a health check and rotated logs. RMI and JMS rely on the private network's WireGuard encryption instead of TLS of their own ([ADR 0020](docs/adr/0020-the-private-network-carries-rmi-and-jms-without-tls.md)).

## Security in short

- **Who sent it.** Every score, heartbeat and organizer command is signed. Keys are bound once, with a one-time code; codes are written to files and never shown on screen.
- **Tampering.** The hash chain, the fingerprints on the Hedera testnet and the audit tool make any later change visible.
- **Time tricks.** Deadlines are measured on the server's monotonic clock (a clock that only moves forward), so changing a laptop's date does nothing.
- **Java deserialization.** Every RMI stream passes an allow-list filter that ends by refusing everything else, plus the JDK's own filters for the registry and the distributed garbage collector.
- **Exposure.** RMI, JMS, CORBA and UDP ports never face the internet. Every link that leaves the private network (browsers, Neon, Hedera, Vertex AI) uses TLS.
- **Secrets.** Keys and codes never go into the repository or a log.
- **Abuse.** Limits per judge and per address on calls, failed enrollments, heartbeats and WebSocket connections; AI spending capped in the server.

Full list of threats (STRIDE), failures and defences, each with its test: [docs/threat-model.md](docs/threat-model.md).

## Testing in short

- Unit and rule tests (JUnit), tests with fixed random seeds for rules that must hold in every order, and tests with many threads for parallel submissions.
- Integration tests against the real middleware: an embedded ActiveMQ broker and a real RMI registry; one test runs the whole skeleton in one JVM.
- Mutation testing (PIT): planted small faults the tests must catch, at least 70% in each logic module.
- The Python service and the whole CORBA chain tested in containers.
- The web page: unit tests (Vitest) and a colour contrast check.
- Load: 30 judges and 100 browser viewers at once. In every local run, no evaluation refused, no error, and every ranking reached every browser (18,000 of 18,000). The same page reports where the delay comes from: on a busy laptop's disk, a send could wait several seconds for the record's disk write.

Details: [docs/test-strategy.md](docs/test-strategy.md), [docs/load-test.md](docs/load-test.md), [docs/multi-machine-test-plan.md](docs/multi-machine-test-plan.md).

## Project management

- **Branches and pull requests.** Every change is made on its own branch (`feat/...`, `fix/...`, `docs/...`), opened as a pull request, and reviewed by the other team member before it is merged into `main`. `.github/CODEOWNERS` names the owner of each area, who is asked to review it. Issues use the templates in `.github/ISSUE_TEMPLATE` (bug, task).
- **Commits** follow Conventional Commits (`feat(server): ...`), with a body that says why.
- **Continuous integration** (GitHub Actions, `.github/workflows/ci.yml`) runs on every push and pull request: the Java build with every test, mutation testing, and the Python service with the CORBA bridge in containers.
- **Decision records.** Each important choice (versions, the role of each technology, the cloud setup, the fairness model, the peer-review form and more) is an Architecture Decision Record in [docs/adr/](docs/adr/), with its context, the options and the consequences.
- **Requirements first.** [docs/design.md](docs/design.md) numbers every requirement; tests and threat rows cite those numbers.

## Team

| Member | Main areas |
|---|---|
| Mohamed Yakoubi | Score server (RMI, JNDI), signatures and record, ledger anchoring, judge and organizer apps, AI helpers, deployment |
| Wael Riahi | Messaging (JMS), presence (UDP), web gateway and public page, projector, judge bots, CORBA bridge, fairness analysis |

Course: *Développement d'applications réparties*, LSI 3, Faculté des Sciences de Sfax, 2026-2027. Teacher: Amal Abid.

## Credits

Photo at the top: "Wrought iron gate St Michael's church" (St. Michael's church gate, Charleston, South Carolina), by MauraWen, licensed under [Creative Commons Attribution 4.0 International (CC BY 4.0)](https://creativecommons.org/licenses/by/4.0/). Source: [Wikimedia Commons](https://commons.wikimedia.org/wiki/File:Wrought_iron_gate_St_Michael%27s_church.jpg). Cropped and resized for this page.
