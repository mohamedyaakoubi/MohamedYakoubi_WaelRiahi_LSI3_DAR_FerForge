# Fer forgé: load, delay and hardening (slice S11)

This page says how the load is made, what was measured, and how to repeat it. Requirements: N1 (delay measured and published), N2 (30 judges and 100 viewers at once), N3 (servers in containers on the cloud machine). Threat rows T86 to T93 ([threat model](threat-model.md), section 4u).

## 1. The tool

The `load-test` module builds one jar, `load-test/target/ferforge-load-test.jar`, with four commands:

| Command | What it does |
|---|---|
| `judges` | Many judges in one process, each on its own thread with its own Ed25519 key, as separate laptops: enroll with a one-time code, read the open round, evaluate every team once in a random order (signed, sent over RMI), and send a signed UDP heartbeat every 2 s. One JMS subscriber per process listens to the ranking and presence topics, as a room screen and the organizer's console do. |
| `viewers` | Many browsers: each keeps a WebSocket on the gateway's `/live?after=0` and reads `/api/ranking` over HTTP every 15 s, as a page reload does. |
| `reset-probe` | One read call every 500 ms, each timed; after a failure the service is looked up again, as the judge app does. Used while the server restarts, and, with no restart, to measure the delay of a call. |
| `report FOLDER` | Joins every log in the folder and writes `summary.txt`. |

Every process writes one timed line per event (`micros,source,kind,who,key,value`). A ranking's number is the record position of the evaluation plus one, so each receipt is joined to its ranking by number. The containers of one machine share one clock, so a receipt written by one container and a WebSocket push seen by another can be compared. Codes are read from the organizer's codes file into memory and never written to a log (T91).

**What is measured:**

- *send to receipt*: from the judge's "send" to the server's signed receipt back on the judge's side (one RMI call, the signature check, the record write with its disk flush).
- *receipt to ranking (JMS)*: from that receipt to the ranking with that evaluation reaching a JMS subscriber, as a room screen gets it.
- *receipt to ranking (WebSocket)*: the same ranking reaching each browser through the gateway.
- *first heartbeat to shown present*: from a judge's first heartbeat to the first presence picture that shows the judge online. The server publishes the picture every 2 s, so this is at most about 2 s by design.
- Errors, refusals, closed WebSockets, HTTP answers by status, and the CPU, memory and process count of every container (`docker stats`, once a second).

**Heartbeats and the per-address limit.** The server takes at most 5 heartbeats a second from one address (T40), and a judge sends one every 2 s. The server counts packets in each one-second window, and judges that enrolled together send in the same second, so the worst second holds one packet per judge, plus one sent late. The limit is not raised for the test (T90): one process sends heartbeats for at most 4 judges, and the local run puts its 30 judges in 10 containers of 3, each with its own address, as 30 laptops would have. A run from a single laptop sends evaluations for all its judges and heartbeats for 4 of them. In the room each laptop has its own private-network address, so real judges never share the limit.

## 2. Local run

`load-test/run-local.sh` starts the server and the gateway in Docker with the same locks as the cloud machine (section 4), creates the event `events/load-test.json` (6 teams, the jury grid), issues 30 codes, opens a round, then starts 10 judges containers (3 judges each) and one viewers container (100 viewers), and samples `docker stats`.

```
./mvnw -pl server,gateway,organizer-app,load-test -am verify
load-test/run-local.sh up
load-test/run-local.sh run R1 10000     # 30 judges at a room's pace: a mean pause of 10 s between a judge's evaluations
load-test/run-local.sh run R2 2000      # five times faster
load-test/run-local.sh run R3 0         # no pause: every judge sends as fast as it can
load-test/run-local.sh reset-probe RESET
load-test/run-local.sh down
```

## 3. Local results (2026-12-06)

Machine: one Windows laptop, Docker Desktop with 12 CPUs and 7.6 GiB. Other Maven builds and containers ran on the same laptop during every run, so these are numbers under a busy machine, not a clean one. Every run: 30 judges, 6 teams, 180 evaluations, 100 viewers. Delays in milliseconds, as median / 95th percentile / maximum.

**Record on an in-memory disk** (`DATA_IN_MEMORY=1`), which shows the cost of everything except the disk:

| Run | Pace | Send to receipt | Submit call alone | Receipt to ranking, JMS | Receipt to ranking, WebSocket | WebSocket rankings received |
|---|---|---|---|---|---|---|
| Room pace | mean pause 10 s | 9.1 / 713.7 / 1408.2 | 4.0 / 226.0 / 359.0 | -1.9 / 2.4 / 18.5 | 1.4 / 441.3 / 949.5 | 18000 of 18000 |
| Five times faster | mean pause 2 s | 35.1 / 850.9 / 1242.7 | 14.0 / 521.0 / 836.0 | -4.1 / 10.5 / 35.3 | 1.7 / 169.1 / 535.5 | 18000 of 18000 |
| Burst | no pause (180 evaluations in a few seconds) | 937.6 / 1305.2 / 1969.9 | 864.0 / 1230.0 / 1869.0 | -1.8 / 80.0 / 542.5 | 243.7 / 789.5 / 1316.1 | 18000 of 18000 |

**Record on the laptop's Docker disk:**

| Run | Pace | Send to receipt | Receipt to ranking, JMS | Receipt to ranking, WebSocket |
|---|---|---|---|---|
| R1 | mean pause 2 s | 545.9 / 5914.7 / 6069.8 | -1.6 / 8.8 / 15.6 | 3.9 / 34.2 / 135.7 |
| R2 | mean pause 2 s | 342.9 / 2999.7 / 3337.3 | -1.6 / 3.2 / 10.9 | 1.7 / 14.8 / 62.6 |
| R3 | mean pause 10 s | 2432.9 / 9721.3 / 11042.9 | -1.7 / 8.4 / 40.5 | 1.9 / 34.8 / 3026.2 |

In every run: 0 evaluations refused, 0 errors, 0 rankings missing on JMS, no WebSocket closed, every HTTP read answered 200 (median about 2 ms). The server used at most 133 MiB of memory (limit 640 MiB) and 128 threads (limit 1024); the gateway at most 162 MiB (limit 512 MiB). "Receipt to ranking, JMS" is below zero because the server publishes the ranking before it returns the receipt.

**What sets the delay.** With the record in memory, a send costs a few milliseconds and the pushes to 100 browsers take a few milliseconds at the median. With the record on disk, the sends wait: the server's time stamp in each record shows that the wait comes before the record is written, and 40 thread dumps taken during a run found the scoring lock held inside a disk flush in 21 of 22 cases (each evaluation flushes the comments file and the record, both inside the one lock that keeps the round's rules exact). A flush on the laptop's Docker disk took 1.6 ms at the median when the laptop was quiet, and 55 ms at the median, 914 ms at the 95th percentile and 9.4 s at worst while other builds ran. The cloud machine's disk must therefore be measured in the live run (section 5); in slice S1 a submit there took 45 ms, of which about 11 ms on the server.

**Found on the way:**

- The broker could hold up the scoring path when one subscriber stopped reading (fixed, threat row T86, `BrokerSetupTest`).
- The first rule of 8 heartbeat judges per address was wrong: the limit counts each second, not the average (fixed, now 4).
- Heartbeats wait for the same lock as the scores (the check needs the judge's key), so a slow flush delays them, and they are then handled in a burst that the per-address count reads as too many from one address. In the disk runs with 3 judges per address, hundreds of heartbeats were dropped this way; with the record in memory, 2 to 36 per run. Presence then shows "away" for a judge who is there. This is reported as a fault to fix in the server, not in this slice.
- The organizer tool adds to an existing codes file, so a run that reused a name handed out old codes; the failed enrollments then reached the server's limit of failed attempts per address. The script now starts each run with a new file.

## 4. Hardening of the server container, and the reset wait

The cloud machine's start script (`deploy/vm-startup.sh`) and the local script run the server with: a read-only root file system and a 64 MiB in-memory `/tmp` (Java's temporary files and the broker's temporary store), every Linux capability dropped, `no-new-privileges`, 640 MiB of memory with no swap, at most 1024 processes and threads, its log rotated at 10 MB (3 files), and `--restart unless-stopped`. The image has a health check on the registry and broker ports and exits when the Java heap is full, so Docker restarts it and the record rebuilds the state. The engine rotates the log of every container on the machine. The hardened container started, passed its health check and carried every run above; `docker inspect` showed the settings in force.

The memory limits of all containers on the 2 GB cloud machine add up to 2048 MiB (server 640, gateway 512, fairness 512, bridge 256, tunnel 128). They are ceilings, not reservations: the measured peaks are far lower (server 133 MiB, gateway 162 MiB).

**Reset wait** (threat row T93), one read call every 500 ms:

| Case | Longest single call | Outage seen by the judge |
|---|---|---|
| Before slice S11, a reset of the cloud machine | about 34 s | |
| Server frozen for 30 s (`docker pause`: connections accepted, no answer) | 20.0 s | 30.1 s, two failed calls |
| Server restarted (`docker restart`) | 143 ms | 3.0 s, six refused connections |

The longest call is 20 s, not the 15 s answer limit alone: the JDK checks a pooled connection with a ping before reusing it, and that ping waits for the socket's read limit (15 s); the call then opens a new connection, which the frozen server accepts but never answers, and the handshake limit (5 s) ends it (JDK 25 source, `sun/rmi/transport/tcp/TCPConnection.java` `isDead()` and `TCPChannel.java`, read 2026-12-06). Before the time limits a call waited until TCP gave up.

Files: the measurement folder holds every run's logs, `summary.txt`, `stats.txt`, `pids.txt`, the record times, the flush probe and the thread dumps (kept on the team's machine, not in the repository).


## 5. Live run on the cloud machine

The same tool runs from a laptop on the private network against the cloud machine. What it needs:

1. An event folder of its own on the cloud machine, so the load never touches a real event's record: deploy with a new folder name (for example `load-1`).
2. The organizer, from the laptop: `enroll`, `create-event events/load-test.json`, `issue-codes CODES.csv --hours 6 L-01 ... L-30`, `open-round L1 1800`.
3. On the laptop (judges and viewers in one process each; heartbeats for 4 judges only, see section 1):

```
java -jar load-test/target/ferforge-load-test.jar judges    # FERFORGE_HOST=<private address> FERFORGE_CODES_FILE=CODES.csv
                                                            # FERFORGE_PAUSE_MS=10000 FERFORGE_BEAT_JUDGES=4 FERFORGE_OUT=judges.csv
java -jar load-test/target/ferforge-load-test.jar viewers   # FERFORGE_GATEWAY=https://<public gateway> FERFORGE_ORIGIN=<the page's origin>
                                                            # FERFORGE_VIEWERS=100 FERFORGE_DURATION_S=90 FERFORGE_OUT=viewers.csv
java -jar load-test/target/ferforge-load-test.jar report FOLDER
```

   Start the viewers first, and give the judges `FERFORGE_START_AT` (epoch milliseconds) about 30 s ahead, so the viewers are connected before the first evaluation. Both processes run on the same laptop, so their clocks agree.

   The viewers reach the gateway through the TLS proxy, so they all come from the laptop's one public address: 100 connections stay under the gateway's 150 per address. If the proxy refuses or slows them as automated traffic, that is part of the result and is written down.

4. The server's share of a send: "submit call alone" minus the network's round trip (`tailscale ping`, section 6). In slice S1 it was about 11 ms on the cloud machine's disk; under load it shows whether disk flushes queue up as they did on the laptop.
5. CPU of the cloud machine during the run: the cloud console's monitoring page of the machine. The start script prints the server container's health to the serial console after each boot.
6. The reset wait on the real machine: `reset-probe` (`FERFORGE_DURATION_S=180`) from the laptop while the machine is reset from the cloud console or `gcloud compute instances reset`. Expected: no call longer than about 20 s, then calls succeed once the server is up again.
7. No run with the record in memory is needed there: the local in-memory runs already give the cost of everything except the disk.

## 6. Delay between a laptop and the cloud machine

Method, from each laptop that will be used in the room (the developers' laptops, then the room's network on the day):

1. `tailscale ping --c 50 <machine>`: the network's own round trip, and whether the path is direct or relayed (a relayed path adds a hop).
2. `reset-probe` with no restart (`FERFORGE_DURATION_S=60`): 120 timed read calls over RMI; the median and 95th percentile of the "ok" lines are the delay of one call.
3. A `judges` run with one judge and every team: send to receipt and receipt to ranking over the real path.

Each run leaves its files with the date, the laptop and the network used. Earlier measurements from a laptop in Tunisia to the machine in Milan: TCP handshake median 38.8 ms, send to ranking median 123.5 ms, p95 430.3 ms (one judge, slice S1).
