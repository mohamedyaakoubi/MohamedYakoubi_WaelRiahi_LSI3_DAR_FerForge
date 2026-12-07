<div align="center">

<img src="docs/images/gate-logo.jpg" alt="A black wrought-iron gate with scrolls and rosettes in front of a white church wall" width="160">

# Fer forgé

**A jury system for hackathons and class peer reviews, where every score is signed and nobody can change it afterwards without the audit showing it.**

[![CI](https://github.com/mohamedyaakoubi/MohamedYakoubi_WaelRiahi_LSI3_DAR_FerForge/actions/workflows/ci.yml/badge.svg)](https://github.com/mohamedyaakoubi/MohamedYakoubi_WaelRiahi_LSI3_DAR_FerForge/actions/workflows/ci.yml)
[![Java 25](https://img.shields.io/badge/Java-25-2b3a4a)](pom.xml)
[![JavaFX 25](https://img.shields.io/badge/JavaFX-25-2b3a4a)](pom.xml)
[![Python 3.14](https://img.shields.io/badge/Python-3.14-2b3a4a)](deploy/fairness.Dockerfile)
[![RMI · JMS · CORBA · UDP](https://img.shields.io/badge/RMI%20%C2%B7%20JMS%20%C2%B7%20CORBA%20%C2%B7%20UDP-course%20technologies-2b3a4a)](#how-it-works)
[![Hedera: testnet](https://img.shields.io/badge/Hedera-testnet-2b3a4a)](https://hashscan.io/testnet/topic/0.0.11766142)
[![Licence: Apache 2.0](https://img.shields.io/badge/Licence-Apache%202.0-2b3a4a)](LICENSE)

[What it looks like](#what-it-looks-like) · [How it works](#how-it-works) · [Use it for a real event](#use-it-for-a-real-event) · [Run it](#run-it) · [Tests](#tests) · [Security](SECURITY.md)

</div>

> [!NOTE]
> **State on 7 December 2026.** Everything runs on one Google Cloud machine, and the public page is online (its address is in this repository's description). The server started again from an empty record on 7 December, ready for the first real event; the demonstration event shown in the video is no longer online. The load test of 30 judges and 100 viewers has run on a laptop, not yet against the cloud machine.

## What it looks like

**The organizer console, after a fairness analysis.** Every organizer task is a form in one of four tabs; the results appear on the right.

<img src="docs/images/console-results.png" alt="The organizer console with four tabs on the left (Event, Codes, Round, Results), the judges and their progress on the right, and below them the fairness flags of round R1, the first saying the winner is not certain" width="100%">

**The judge app.** The form is built from the teacher's grid, with the French wording under each criterion. On the left, the evaluation already received, with its place in the record.

<img src="docs/images/judge-app.png" alt="The judge app connected to the cloud machine: the evaluation form for the team Atlas Mesh, and on the left Zitouna Queue marked Received, record entry 35, receipt verified" width="100%">

**The public page.** The live ranking, and what the check of the record found.

<p>
<img src="docs/images/web-ranking.png" alt="The public page's live ranking: six teams by average, two tied teams sharing rank 4, a Live marker and the round's time left" width="49%">
<img src="docs/images/web-audit.png" alt="The public page's audit status: the record checks out, 21 of 21 judge signatures valid, 183 fingerprints on the Hedera testnet matching the record" width="49%">
</p>

## Why it exists

- A ranking kept in a spreadsheet on the organizer's laptop can be edited after the fact, and nobody would know.
- A shared form shows the result, but not who changed what, or when.
- A strict judge pulls down every team they score, and with few evaluations per team, two neighbours in a ranking may not really differ.

## What it does

| For | It lets them |
|---|---|
| An organizer | Create the event, give out one-time codes, open and close rounds, see who is online, run the fairness analysis, choose the ranking that counts, see who reviewed whom to grade a peer review, and finish the event to start the next, all from the organizer console |
| The server owner | Give other organizers a space of their own on the same server, with their own events, codes, judges and record |
| A scorer (a jury member, or a student in a peer review) | Score teams with a one-time code, from a browser with nothing to install or from the judge app, with a signed receipt for each score; in a peer review, read the comments about their own team after the round |
| Everyone in the room | Follow the live ranking on the projector |
| Anyone | Follow the ranking on the public page, and check the record with a free tool, with no password and no server |

- **Signed scores.** Every evaluation is signed with the judge's own key (Ed25519, a digital signature method). The server answers with a signed receipt.
- **A record that shows changes.** Each record entry holds the fingerprint (SHA-256 hash) of the entry before it, a hash chain. The latest fingerprint is published on the Hedera testnet, a public ledger, so even a record rebuilt from scratch fails the audit.
- **The server's clock decides.** Deadlines are measured on the server, never on a judge's laptop.
- **Nothing lost when the network stops.** A signed evaluation waits on the scorer's device (the judge app sends it by itself when the server is back; the browser keeps it for **Send again**), and each counts once.
- **A fairness check.** A Python service estimates how strict each judge is and how certain each rank is. It only raises flags; the organizer decides, and the choice is recorded.
- **A private off-site copy.** The record and the comments are copied to a PostgreSQL database (Neon), each line encrypted on the server (AES-256-GCM) before it leaves, so the database's owner reads nothing.
- **AI helpers that only advise.** Gemini points out a comment that does not fit its score, and drafts summaries the organizer approves. It never changes a score or a ranking, and its spending is capped in the server.

## How it works

![The programs of Fer forgé: the judge app, the organizer console and the projector on the laptops of the private network; the score server, the web gateway, the tunnel connector, the CORBA bridge and the Python fairness service on the cloud machine; the Hedera testnet, Neon, Gemini, the browsers and the public page outside](docs/diagrams/architecture.png)

The drawing is made by [docs/diagrams/make_architecture.py](docs/diagrams/make_architecture.py); [architecture.drawio](docs/diagrams/architecture.drawio) opens in draw.io.

The path of one score:

1. The judge app signs the evaluation with the judge's key and saves it in an outbox file on the laptop.
2. It calls the server's score service through **RMI**, found by its name through **JNDI**.
3. The server checks the signature, that the round is still open by its own clock, and that the team is not the judge's own team.
4. It adds the evaluation to the record, writes it to disk, and returns a signed receipt.
5. It publishes the new ranking once on a **JMS** topic. The broker pushes it to every projector, organizer console and the web gateway, which passes it to browsers over WebSocket.
6. On their own threads, the server publishes the record's fingerprint on the Hedera testnet and copies the new entries to Neon.

Each laptop also sends a signed **UDP** heartbeat every 2 seconds, so the organizer sees who is online. For the fairness analysis, the server sends one JSON line over a **TCP** socket to a small Java 8 bridge, which calls the Python service through **CORBA**.

| Course technology | Its job here |
|---|---|
| RMI and its registry | Commands from the apps to the server; the signed receipt comes back in the same call |
| JNDI | The apps find the server's services by name |
| JMS (ActiveMQ) | The live ranking and presence, sent once to every screen |
| UDP sockets | Heartbeats: small, frequent, and a lost one is replaced 2 seconds later |
| TCP socket | One JSON line each way between the server (Java 25) and the bridge (Java 8) |
| CORBA | Java calls the Python fairness service, both generated from one IDL contract |
| Threads | Anchoring, the off-site copy, the analysis and AI calls run beside the scoring path |
| Docker | One container per server program |
| TLS | Every link that leaves the private network |

## Tech stack

| Part | Built with | Why |
|---|---|---|
| Score server, web gateway, tools | Java 25, Maven | The course technologies are spoken by Java programs |
| Desktop apps | JavaFX 25, AtlantaFX | Windows for the people in the room, light and dark themes, text contrast at least 7:1 |
| Messaging | ActiveMQ 6.4 | JMS publish and subscribe, embedded in the server |
| Fairness analysis | Python 3.14, numpy, omniORBpy | The statistics, reached through CORBA |
| CORBA bridge | Java 8 and its ORB | The CORBA classes left the JDK in Java 11 |
| Public page | TypeScript, Vite, Tabler styles | A static page with nothing to install for viewers |
| Ledger | Hedera testnet | A public clock and fingerprints nobody in the event controls |
| Off-site copy | Neon PostgreSQL | A second copy of the record, restored once to prove it |
| AI helpers | Gemini on Vertex AI | Advice and drafts, capped per judge and per day |
| Hosting | Google Cloud, Docker, Tailscale, Cloudflare tunnel, Vercel | One small machine; no port of it faces the internet |

Security is described in [SECURITY.md](SECURITY.md).

## Use it for a real event

Fer forgé has three roles, and the server enforces them:

- **The organizer** runs the event from the **organizer console**: the teams, the grid, the one-time codes, the round, the results. The organizer never scores.
- **A scorer** grades teams with the event's grid. The server has one kind of scorer. Whether they are a jury member at a hackathon or a student in a class peer review depends only on the event the organizer created and on who got a code. Each evaluation is signed with the scorer's own key, so the organizer cannot write or change a score in their name, and the server refuses a scorer's evaluation of their own team.
- **Viewers** follow the live ranking and the audit status on the public page.

A scorer gets a one-time code from the organizer, then scores in one of two ways. Both reach the same server check (`enrollJudge`, then the same signature, deadline and own-team checks), and the same code works in either, on one device only: the code binds to the first key that uses it.

| | In a browser, on the public page | In the judge app (`FerForgeJudge.zip`) |
|---|---|---|
| Install | Nothing | The app, and an invitation to the private network (Tailscale) |
| Path to the server | HTTPS through a Cloudflare tunnel to the web gateway, which calls the server through RMI | RMI straight to the server, over the private network |
| Scorer's key | Ed25519 made by the browser (WebCrypto), not extractable, kept in the browser's storage | Ed25519 made by the app, kept in the `.ferforge` folder of the user folder |
| Network drops | The signed evaluation stays in the browser; the scorer presses **Send again** | The signed evaluation stays in the app's outbox; a background loop sends it when the server answers |
| Presence | None: the organizer sees "never seen" | A signed UDP heartbeat every 2 seconds: the organizer sees "here" or "away" |
| Comment check by AI | **Check comment** under each comment | **Check comment** |
| Live ranking | WebSocket from the gateway, which listens to the JMS topic | Not shown in the app (it is on the room's projector and the public page) |
| Best for | Many scorers who will not install anything (a class peer review) | Few scorers in a room, on an unreliable network, with the organizer watching who is present (a live jury) |

The other two apps: the organizer needs `FerForgeConsole.zip`, and a room with a projector runs `FerForgeProjector.zip`, which shows the ranking through JMS. The three apps are on the [latest release](../../releases/latest), with `SHA256SUMS.txt` to check them (see [the app folders](#run-it) below), and all three reach the server over the private network.

### Spaces: one server, many organizers

Each organizer runs a **space** of their own on the same server: their events, codes, judges, rounds, ranking and record, which no other organizer sees or commands.

- The **server owner's space** is `main`. Its organizer enrolls with the **bootstrap code**: a one-time secret set by whoever starts the server (our deploy reads it from a local secrets file and never prints it). Pressing **Enroll** with it makes the console create the organizer's private key, kept in the `.ferforge` folder of the user folder; the server records only the public half, and from then on accepts commands signed with that key only. The code cannot make a second organizer.
- In the console's **5. Spaces** tab, the owner types a title and presses **Create the space and save its organizer code...**. The server writes a signed `space-created` entry to the main record (with the code's fingerprint, never the code) and the code goes into a file. The owner sends that file to the new organizer, with the server's Tailscale share link.
- The new organizer enrolls a fresh console with that code, in the same **Bootstrap code** field. The console then runs that space only; the **Space** line under the connection shows which.
- A judge's or reviewer's code finds its space by itself. A room screen types the server's address and the space in the projector's bar. The public page of a space is the page's address with `?space=<id>`, for example `https://ferforge.mohamedyaakoubi.com/?space=dar-class`.

**The private network for each organizer's people.** The apps reach the server over Tailscale. The server owner shares the server machine with a reusable invite link (Tailscale admin console, Machines, Share). Each person who needs an app (the organizer, the judges, the room PC) installs Tailscale, signs in with any account and opens the link; they reach that one machine and nothing else of the owner's network, and they take none of its seats. Browsers need none of this.

### Ending an event

In **1. Event**, **Finish this event** (with a reason, after the round is closed) writes an `event-ended` entry to the record. Nothing is erased: the record, its anchors and its audit stay. The event's codes stop working, and the next event can be created on the same server. Round ids stay unique across events; the **3. Round** tab suggests the next free one.

### Organizer: the console

<img src="docs/images/console-codes.png" alt="The organizer console's Codes tab: one reviewer per team filled in by Fill the list, codes valid for 168 hours, and the button Issue the codes to a file" width="70%">

**First time only.** Start the console, type the server's address and press **Connect**. On the server owner's PC that is `ferforge-1`; everyone who reaches it through a Tailscale share types its full name, `ferforge-1.<tailnet>.ts.net`, because a shared machine answers only to that name. Type the bootstrap code and press **Enroll**. Your console makes a private key, kept in the `.ferforge` folder of your user folder; it is your organizer identity.

Then work through the tabs in order.

1. **Event.** Type the title, pick the grid ("Course peer review (DAR grid of the teacher)" or "Hackathon jury"), type the teams one per line, and press **Create the event**. The teams get the ids `team-01`, `team-02` and so on, in the order typed.
2. **Codes.** List who reviews, one per line, as `id, own team` (for example `rev-01, Distributed chat`); a hackathon judge has no team, so give the id only. For a peer review, type the number of reviewers per team and press **Fill the list**. Set how long the codes stay valid, then press **Issue the codes to a file...**. The codes go into that file only, never on screen. Give each person only their own line. To cancel a code that was not used yet, type the reviewer's id and press **Cancel the code**.
3. **Round.** Type a round id (for example `R1`) and its length in minutes, hours or days, up to 30 days. Optionally type a number of reviewers per team: the server then plans who reviews whom, and nobody gets their own team. Press **Open**. **Extend** gives more time, with a reason that is recorded. Mark a team **late** or **on time** for the grid's deadline point. **Close** ends the round early; otherwise the server's clock closes it.
4. **Results.** Press **Run the fairness analysis**: the flags appear on the right, and nothing is changed. **Save the report...** keeps the full analysis. After the close, choose the **raw** or **adjusted** ranking with a reason and press **Record this choice**. The AI buttons write a plain-words summary of the results, and a draft summary of the comments each team received; read the draft, then press **Approve it for the team**. **Show who reviewed whom** lists each reviewer, their own team, the teams they scored, the marks and the words, and **Save as CSV...** writes the same for grading; only the organizer gets it.
5. **Spaces** (the server owner only). Type a title and press **Create the space and save its organizer code...** (see [Spaces](#spaces-one-server-many-organizers)).

### Scorer in the judge app

1. Start the judge app, type the server's address and press **Connect**.
2. Type your one-time code and press **Enroll**. Your app makes your key and remembers the server's key: a server with another key is refused.
3. Pick a team, fill in the form and press **Sign and send**. A comment is required for a mark of 0, a full mark, or a mark below half the criterion's maximum.
4. Each evaluation of the round shows its state: **Received** (recorded, receipt verified), **Waiting** (saved on the laptop, sent when the server is back), **Refused** (with the reason) or **Not verified** (tell the organizer).

### Scorer in a browser

<img src="docs/images/web-peer.png" alt="The public page's Peer review tab: a field for the 24-letter one-time code and the button Enroll this browser" width="60%">

1. Open the public page and go to the **Peer review** tab (its name on the page, whatever the event).
2. Type your one-time code and press **Enroll this browser**. Your browser makes a private key that never leaves it. If the code belongs to another organizer's space, the page moves to that space. An enrolled browser can take a later event's code with **Use a new code**.
3. Choose a team (never your own) and fill in the event's grid. A comment is required for a score of 0, a full mark, or below half the maximum. The final comment has two required parts, **What works** and **What to improve**.
4. Press **Sign and send**. After the round closes, the same page shows the comments about your own team, without reviewer names.

### Room screen: the projector

Start the projector app on the room's PC (it joins the private network like the other apps). Type the server's address and the space the organizer gives (`main` for the server owner's), and press **Show the ranking**. The bar hides and the projector remembers both; a click on the title brings the bar back. The footer says whether the ranking on screen is live.

### Viewers

**Live ranking** follows the round as it happens; teams with the same average share a rank. **Audit status** shows whether the record's hash chain holds and matches the fingerprints on the Hedera testnet.

## Run it

You need JDK 25 (for example Eclipse Temurin 25). The Maven wrapper downloads Maven. Docker is needed only for the fairness service, the CORBA bridge and the judge bots.

1. Build and run every test:

   ```
   ./mvnw verify
   ```

2. Start the server with a bootstrap code of at least 24 letters:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar server/target/ferforge-server.jar
   ```

3. Open the windows, then follow [Use it for a real event](#use-it-for-a-real-event):

   | Command | What it opens |
   |---|---|
   | `./mvnw -pl organizer-console javafx:run` | The organizer console |
   | `./mvnw -pl judge-app javafx:run` | The judge app |
   | `./mvnw -pl projector-app javafx:run` | The projector |

   On another computer, set `FERFORGE_HOST` to the server's address first.

> [!WARNING]
> The bootstrap code binds the organizer role to the first console that enrolls with it. Keep it secret until you have enrolled.

The details below are collapsed; click one to open it.

<details>
<summary><b>Run it on one computer, step by step, with the command-line tool and the judge bot</b></summary>

1. Start the server with a bootstrap code for the organizer. Make one of at least 24 letters; it is used once, to bind the organizer's key:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar server/target/ferforge-server.jar
   ```

   It prints the ports it listens on and the fingerprint of its receipt key. Its record, the comments and the key are kept in the folder `data`.

2. Open the organizer's console: `./mvnw -pl organizer-console javafx:run`, and follow [the organizer guide](#organizer-the-console). Or use the command-line tool:

   ```
   FERFORGE_ORGANIZER_CODE="ABCD-EFGH-JKMN-PQRS-TVWX-YZ23" java -jar organizer-app/target/ferforge-organizer.jar enroll
   java -jar organizer-app/target/ferforge-organizer.jar create-event events/demo-peer-review.json
   java -jar organizer-app/target/ferforge-organizer.jar issue-codes codes.csv rev-1:team-01 rev-2:team-02 judge-1
   java -jar organizer-app/target/ferforge-organizer.jar open-round R1 3600
   ```

   The codes go to `codes.csv` only, never to the screen. `rev-1:team-01` means that reviewer belongs to team-01 and can never evaluate it. The console and the tool share the same key file, so a key bound with one works in the other.

3. Open the projector: `./mvnw -pl projector-app javafx:run`. Started in the middle of a round, it shows the current ranking at once. If the server or the network stops, its footer says since when it is reconnecting and how old the ranking on screen is, and it comes back by itself.

4. Open the judge app: `./mvnw -pl judge-app javafx:run`, and follow [the judge guide](#judge-the-desktop-app).

5. Or let the bot evaluate every team and measure the delays:

   ```
   FERFORGE_HOST=localhost FERFORGE_ENROLL_CODE="the judge's code" java -jar judge-bot/target/ferforge-judge-bot.jar
   ```

   With `FERFORGE_OUTBOX_DIR` set to a folder, the bot sends through the judge app's outbox instead, and writes when each evaluation was made, when the server answered and how many tries it took: run it while the server restarts to see the outbox at work. In both modes the bot sends a heartbeat every 2 seconds, like the judge app; `FERFORGE_STAY_S` keeps it going that many seconds after the evaluations. The bot also reads its code from a file named by `FERFORGE_ENROLL_CODE_FILE`, which is how containers get it (a variable shows in `docker inspect`).

To use another computer, set `FERFORGE_HOST` to the server's address before starting the organizer tool, the console, the judge app, the projector or the bot.

</details>

<details>
<summary><b>Organizer commands of the command-line tool (for scripts and tests)</b></summary>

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

</details>

<details>
<summary><b>The public page and the web gateway, on one computer</b></summary>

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

</details>

<details>
<summary><b>The fairness service and the CORBA bridge</b></summary>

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

</details>

<details>
<summary><b>Audit a copy of the record</b></summary>

Anyone with a copy of the record can check it, with no secret and no server:

```
java -jar audit-tool/target/ferforge-audit.jar data/journal.jsonl [data/feedback.jsonl]
```

It recomputes every fingerprint and stops at the first entry that does not match, checks each score against the key its judge enrolled with and each organizer action against the organizer's key, and, with the comments file, each comment against the fingerprint its judge signed. It ends with `problems: none` and exit code 0, or lists the problems and exits with 1.

With `--anchors TOPIC --event NAME` it also reads the event's anchors on the Hedera testnet through the public mirror node and compares each one with the record: a record changed or removed after an anchor shows up, with the ledger's time ([ADR 0016](docs/adr/0016-anchors-on-the-hedera-testnet.md)).

</details>

<details>
<summary><b>Restore after a lost disk</b></summary>

The server copies the record and the comments to Neon (a hosted PostgreSQL database) after each receipt. To rebuild an event's files from that copy into an empty folder:

```
FERFORGE_OFFSITE_URL=... FERFORGE_OFFSITE_EVENT=s5-demo FERFORGE_OFFSITE_KEY=... java -cp server/target/ferforge-server.jar tn.fss.ferforge.server.offsite.RestoreCli data/restored
```

It checks the whole chain and every comment before writing anything, never writes into a folder that already holds a record, and prints how many entries it restored and the head fingerprint, to compare with the audit of the last copy you trust. Start the server on that folder with the same receipt key, kept outside the disk, and the judges' apps accept it.

</details>

<details>
<summary><b>Server settings (environment variables)</b></summary>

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
| `FERFORGE_OFFSITE_KEY` | none (copy off) | 32 random bytes in Base64 that encrypt every line of the copy (AES-256-GCM) before it leaves the server; a secret, kept apart from the machine, needed to restore. Without it the copy is never sent |
| `FERFORGE_HEDERA_OPERATOR_ID`, `FERFORGE_HEDERA_OPERATOR_KEY`, `FERFORGE_HEDERA_TOPIC`, `FERFORGE_HEDERA_SUBMIT_KEY` | none (anchors off) | The Hedera testnet account that pays, its key (DER), the anchor topic and its submit key (DER); all four or none; the keys are secrets, never logged. Create the topic once with `tn.fss.ferforge.server.anchor.AnchorTopicCli` |
| `FERFORGE_AI_PROJECT` | none (AI helpers off) | The Google Cloud project that pays for the AI helpers; the server signs in with the machine's own service account, so there is no key to store |
| `FERFORGE_AI_TOTAL_USD`, `FERFORGE_AI_DAY_USD`, `FERFORGE_AI_JUDGE_USD`, `FERFORGE_AI_ORGANIZER_USD` | 30, 5, 0.75, 3 | Spending caps in dollars: for all calls, for one day (UTC), for each judge, for the organizer. A call whose worst case would pass a cap is not made |
| `FERFORGE_BRIDGE` | none (fairness analysis off) | The CORBA bridge, `host:port` |
| `FERFORGE_RMI_HOSTNAME` | chosen by Java | The address written into RMI stubs, which clients call back; on the cloud machine, its private-network address |

</details>

<details>
<summary><b>Windows app folders, with no Java needed on the PC</b></summary>

The judge app, the organizer console and the projector can be handed out as Windows app folders. Each folder holds its `.exe` launcher and its own Java runtime, made by `jlink` with only the modules the apps use, so the PC needs no Java. They are app folders in zip files, not `.msi` installers: an `.msi` needs the WiX tools, and a zip needs nothing to open. Each zip is about 45 MB.

To build them, on Windows, with JDK 25, Docker (the Maven build runs in a container, like CI) and Python 3:

```
pwsh -File packaging\windows\build-apps.ps1 -Jdk "C:\path\to\jdk-25"
```

The script builds the modules with the Windows JavaFX jars, makes one runtime, runs `jpackage` for each app, and writes everything to `out\installers`: the app folders in `apps`, one zip per app, `SHA256SUMS.txt` and `clean-pc.wsb`. Before any zip is made, `packaging\windows\check_package.py` checks every file: no codes file, key, `.env`, `.git` or `.ferforge` folder, no test classes, nothing shaped like a one-time code, and each launcher passes exactly the deserialization filter of `pom.xml` (threat model T96 to T99). Its tests: `python -m unittest discover -s packaging/windows -p "test_*.py"`.

Built zips are attached to each [release](../../releases). To use one: unzip, then double-click its `.exe` (for a judge, `FerForgeJudge.exe`). The app is not signed with a paid certificate, so Windows SmartScreen may warn on the first start ("More info", then "Run anyway"). Check the zip first: `Get-FileHash FerForgeJudge.zip -Algorithm SHA256` must equal its line in `SHA256SUMS.txt`. Each folder carries a `README-FIRST.txt` with these steps.

**Clean-PC test.** With Windows Sandbox turned on (Windows Pro, Enterprise or Education; "Turn Windows features on or off", "Windows Sandbox", needs administrator rights once), open `out\installers\clean-pc.wsb`. The sandbox is a fresh Windows with no Java; it sees only the app folders, read-only, and starts the judge app. Closing it deletes everything in it.

</details>

<details>
<summary><b>Judge bots in containers</b></summary>

Each bot container is one more judge machine: its own address, its own one-time code, its own signed evaluations and heartbeats.

```
./mvnw -pl judge-bot -am package
docker build -f deploy/judge-bot.Dockerfile -t ferforge-judge-bot .
python deploy/bots/run_bots.py --server SERVER-ADDRESS --codes codes.csv --bots 10
```

The codes file is the one the organizer tool writes. The runner never prints a code: each one goes to its container as a read-only file, deleted at the end, and the runner then searches every bot's output for every code. It has no default server address, refuses more bots than codes or more than 30 (`--max` raises it), and warns above 10 bots on one PC, because they share one address and the server takes at most 5 heartbeats a second from one address. Its tests: `python -m unittest discover -s deploy/bots -p "test_*.py"`.

To try it with no other machine, `python deploy/bots/local_run.py --bots 10` starts a server container, the organizer tool in a container and the bots on a private Docker network, prints the organizer's status and progress, and removes everything at the end. The plan for the run across real machines is in [docs/multi-machine-test-plan.md](docs/multi-machine-test-plan.md).

</details>

## Tests

Measured on 7 December 2026, on the `main` branch:

| Kind | Tool | Count | State |
|---|---|---|---|
| Java unit, integration and concurrency tests, in 12 modules | JUnit 6, an embedded ActiveMQ broker, a real RMI registry, embedded PostgreSQL | 733 | All pass. 4 run only when the Docker-built CORBA chain is present, which CI provides |
| Python fairness service | pytest | 84 | All pass |
| CORBA bridge, and the whole chain from a signed command to Python and back | JUnit on Java 8, a shell script with Docker | 35 and 2 | All pass |
| Public page | Vitest | 107 | All pass |
| Mutation testing: planted small faults the tests must catch | PIT | 7 modules | 89% to 99% caught, against a floor of 70% |

<details>
<summary><b>Run the tests</b></summary>

```
./mvnw verify                                                     # every Java test
./mvnw install
./mvnw -pl common,messaging,server,judge-app,audit-tool,gateway org.pitest:pitest-maven:mutationCoverage
sh corba-bridge/integration-test.sh                               # the whole CORBA chain, in Docker
cd web && npm ci --ignore-scripts && npm test                     # the public page
```

</details>

Load: 30 judges and 100 browser viewers at once, on one laptop. In every run no evaluation was refused, no error occurred, and every ranking reached every browser (18,000 of 18,000). On a busy disk a send waited up to several seconds for its disk write. Method and numbers: [docs/load-test.md](docs/load-test.md).

## Deploy

| Surface | How it ships |
|---|---|
| Score server, web gateway, CORBA bridge, fairness service | Docker images pinned by digest, started by the cloud machine's start script ([deploy/vm-startup.sh](deploy/vm-startup.sh)). RMI, JMS and UDP ports are open on the private network only |
| The web gateway's public address | A Cloudflare tunnel, opened outward from the machine, so no port faces the internet |
| Public page | Static files built from `web/`, served by Vercel |
| Desktop apps (organizer, judges, room screen) | Windows app folders with their own Java, in zip files on the [releases page](../../releases) |

## Documentation

| Doc | What's in it |
|---|---|
| [docs/design.md](docs/design.md) | Requirements by id, components, interfaces, data, failure handling |
| [SECURITY.md](SECURITY.md) | How to report a problem, and the defences in short |
| [docs/threat-model.md](docs/threat-model.md) | STRIDE threats, failure rows and ASVS 5.0.0 requirements, each with its test |
| [docs/test-strategy.md](docs/test-strategy.md) | Shift-left testing, TDD, the test levels and the Definition of Done |
| [docs/load-test.md](docs/load-test.md) | The load, delay and restart measurements |
| [docs/multi-machine-test-plan.md](docs/multi-machine-test-plan.md) | The run across real machines |
| [docs/adr/](docs/adr/) | 20 Architecture Decision Records |

## Project management

Each change is made on its own branch, opened as a pull request, built and tested by GitHub Actions ([ci.yml](.github/workflows/ci.yml)), and reviewed before it is merged into `main`. Faults found after the main work are GitHub issues, fixed on a branch and closed by their pull request. Commits follow Conventional Commits (`feat(server): ...`) with a body that says why. [CODEOWNERS](.github/CODEOWNERS) names the owner of each area.

## Authors

Built by **Mohamed Yakoubi**: [mohamedyaakoubi.com](https://mohamedyaakoubi.com) · [GitHub](https://github.com/mohamedyaakoubi), and **Wael Riahi**: [GitHub](https://github.com/Waelriahii).

| Member | Main areas |
|---|---|
| Mohamed Yakoubi | Score server (RMI, JNDI), signatures and record, ledger anchoring, judge and organizer apps, AI helpers, deployment |
| Wael Riahi | Messaging (JMS), presence (UDP), web gateway and public page, projector, judge bots, CORBA bridge, fairness analysis |

Mini project of the course *Développement d'applications réparties*, LSI 3, Faculté des Sciences de Sfax, 2026-2027. Teacher: Amal Abid.

## Licence and credits

Copyright 2026 Mohamed Yakoubi and Wael Riahi.

The code and the documents of this repository are under the Apache License, Version 2.0, with its text unchanged. The full text is in [LICENSE](LICENSE), and the credit that travels with the code is in [NOTICE](NOTICE).

**If you copy or change Fer forgé and share it,** the licence asks four things (its section 4): give a copy of the licence, mark the files that you changed, keep the copyright notices, and keep the credit of `NOTICE` in your copy. The licence gives no right to use the name Fer forgé for another product (its section 6), so a changed copy should take a name of its own; it may say that it is based on Fer forgé.

**Please credit the work you build on,** as Fer forgé credits the work below. A line such as "Based on Fer forgé by Mohamed Yakoubi and Wael Riahi", with a link to this repository, is enough. GitHub's button "Cite this repository" gives a citation, from [CITATION.cff](CITATION.cff).

**Fer forgé is built on the work of others:**

- Java libraries: Apache ActiveMQ, Jackson, gRPC, the Hedera Java SDK and the Google Gen AI SDK (Apache 2.0), Jetty (EPL 2.0 or Apache 2.0), JavaFX (GPL 2 with the Classpath Exception), AtlantaFX and SLF4J (MIT), and the PostgreSQL JDBC driver (BSD 2-Clause).
- Python: numpy (BSD 3-Clause and others), and omniORB and omniORBpy (their libraries under the LGPL 2.1, their tools under the GPL 2; omniORB places no restriction on the code its IDL compiler produces).
- The public page: Tabler (MIT), built with Vite (MIT).
- The photo of the gate: "Wrought iron gate St Michael's church" by MauraWen, licensed under [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), from [Wikimedia Commons](https://commons.wikimedia.org/wiki/File:Wrought_iron_gate_St_Michael%27s_church.jpg), cropped and resized. It is not covered by the Apache License.
