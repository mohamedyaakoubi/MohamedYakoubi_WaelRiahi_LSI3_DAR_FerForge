# Fer forgé: multi-machine test plan (slice S12)

This plan proves that the system works across real, different machines (requirement N8), and that judge bots act as extra judge machines (F20). The load target itself (30 judges and 100 viewers, N2) is measured in its own load test; here the point is variety: different PCs, different networks, a PC that never had Java.

Threat and failure rows: [`threat-model.md`](threat-model.md), section 4w (T96 to T102).

## 1. Machines and what each runs

| Machine | What runs on it | How it reaches the server | Requirement ids |
|---|---|---|---|
| Cloud machine | Score server (RMI, JMS broker, UDP presence), web gateway | Itself | N3, F1-F7 |
| Organizer's PC (team member 1) | Organizer console and projector, both from the Windows app folders; the organizer tool; Docker with up to 10 judge bots | Private network (Tailscale) | F17, F19, F20, N8 |
| Team member 2's laptop (Windows 11 Home) | The judge app from its app folder, used by a person; one judge bot run with the app folder's own Java runtime | Private network (Tailscale) | F18, F7, N8 |
| Docker containers on the organizer's PC | Judge bots, one container per judge | Through the PC's private-network address | F20, N8 |
| A clean Windows PC (Windows Sandbox) | The judge app from its app folder, mapped read-only, on a PC with no Java | No private network (start test only) | N8 |
| A phone | The public page in its browser | Internet (HTTPS and WSS) | F6, F16, N8 |
| One PC, alone | A server container, the organizer tool in a container, and N bots, each its own container with its own address | A private Docker network | F20 (local proof, before the live run) |

## 2. Steps of the live run

1. **Organizer's PC: codes and round.** The organizer tool issues one code per bot into a bots codes file, and one code for the person on laptop 2 into a separate file (so a bot never takes the person's code). Then it opens a round.
2. **Organizer's PC: screens.** Start `FerForgeConsole.exe` and `FerForgeProjector.exe` from their app folders, with the server's private-network name.
3. **Organizer's PC: bots.** `python deploy/bots/run_bots.py --server <server address> --codes <bots codes file> --bots 10 --pause-ms 2000 --stay-s 60`. Ten bots is the most that one PC can run: they share one address, and the server accepts at most 5 heartbeats a second per address (T102).
4. **Laptop 2: one bot without installing Java.** Copy `FerForgeJudge.zip` and the bot jar, unzip, and run the bot with the app folder's runtime: `FerForgeJudge\runtime\bin\java.exe -jar ferforge-judge-bot.jar`, with `FERFORGE_ENROLL_CODE_FILE` pointing to a one-line code file that is deleted after the run.
5. **Laptop 2: a person.** The team member opens `FerForgeJudge.exe`, connects, enrolls with their code and sends one evaluation by hand.
6. **Phone.** Open the public page and watch the ranking while the bots send.
7. **Organizer's PC: results.** Save the organizer's `status` and `progress`, the bot runner's report, and window pictures of the console and the projector.

## 3. What is measured

| Measure | Where it comes from | Requirement ids |
|---|---|---|
| Evaluations accepted, refused and counted once | Bot results files; organizer `progress` | F3, F5, F20 |
| Receipts verified with the pinned server key | Bot results files | F18 |
| Delay from "send" to the signed receipt, and from "send" to the ranking through JMS (median, 95th percentile, maximum) | Bot results files | N1 |
| Presence of each bot and of the person's app ("here") | Organizer console | F7 |
| The ranking on the projector and on the phone matches `status` | Window picture; phone screenshot | F6, F16, F19 |
| No code in any output | The bot runner's search (T100) | N6 |
| The app folder starts on a PC with no Java | Windows Sandbox picture | N8 |

## 4. Pass criteria

- Every bot ends with exit code 0: every evaluation accepted once (or refused as its own team), every receipt verified, every ranking received.
- `progress` shows each bot with all its evaluations done; the total in `status` equals the sum of the bots' and the person's evaluations.
- Median send-to-ranking under 500 ms and 95th percentile under 2000 ms over the private network.
- Every bot and the person's app shown "here" in the console while they run.
- The phone shows the same ranking as the projector within a few seconds of the last evaluation.
- The bot runner reports "no code found".
- In Windows Sandbox, the judge window opens with the app folder mapped read-only.

## 5. Results so far

| Run | Result |
|---|---|
| Local bot run, one PC, 10 bots each with its own address (`deploy/bots/local_run.py --bots 10`) | Passed: 40 of 40 evaluations accepted, 40 receipts verified, 40 rankings received; `progress` 4/4 for each bot; no code found in any output |
| Packaged apps on the build PC, against a local server container | Passed: the console showed a bot "here" with 4/4 evaluations (RMI, JNDI and UDP through the bundled runtime); the projector showed the live ranking (JMS) |
| A bot run with the judge app folder's own runtime (step 4), against a local server container | Passed: 4 of 4 accepted, 4 receipts verified, 4 rankings received; no code in its output |
| Windows Sandbox, clean PC | Passed: the judge window opened from the read-only app folder, with no Java installed in the sandbox |
| Live run across the machines in section 1 | Not run yet |

## 6. How to repeat each part

- Windows app folders: see "Windows app folders" in the README.
- Windows Sandbox: build the app folders, then open `out\installers\clean-pc.wsb`. Windows Sandbox must be turned on once ("Turn Windows features on or off", "Windows Sandbox"; needs administrator rights and Windows Pro, Enterprise or Education). Closing the sandbox deletes everything in it.
- Local bot run: `python deploy/bots/local_run.py --bots 10` after `./mvnw -pl server,judge-bot,organizer-app -am package`.
