# Fer forgé: threat model

Version 1. It is extended in every build slice: before a slice's code is written, its threat rows are added here and each row gets a test (or a written reason why it cannot have one). Row ids (T1, T2, ...) are stable.

Method: STRIDE (Spoofing, Tampering, Repudiation, Information disclosure, Denial of service, Elevation of privilege), as used by Microsoft's Threat Modeling Tool, plus the OWASP Application Security Verification Standard (ASVS) 5.0.0 at Level 2 for verification. ASVS requirements are cited per slice in the form `v5.0.0-<chapter>.<section>.<requirement>` once the chapter has been read for that slice.

## 1. Assets

| Asset | Why it matters |
|---|---|
| Accepted scores and round events (the record) | The result of the event; must not change or disappear |
| Judges' private keys | Whoever holds one can score in that judge's name |
| Enrollment codes | Whoever uses one first becomes that judge |
| The round deadline | Decides which scores count |
| Reviewer anonymity (peer review) | Protects reviewers from pressure or revenge |
| AI budget | Paid calls; abuse costs money |
| Cloud project and its credentials | Control over every server |
| Availability during a round | A round that cannot receive scores is lost |

## 2. Actors

Honest judge; dishonest judge (wants to change, add or late-submit scores); team member (wants a better result, or to know who reviewed them); organizer or operator (has the servers; must not be able to change the past unseen); outsider on the internet; anyone holding a stolen or unlocked laptop.

## 3. Trust boundaries

1. Laptop to cloud machine: private network (Tailscale, WireGuard encryption) plus TLS on RMI and JMS.
2. Inside the cloud machine: containers on one private network; only the web gateway is published to the internet.
3. Browser to web gateway: HTTPS and WSS.
4. Cloud machine to outside services: Neon (TLS), Hedera testnet (SDK over TLS), Gemini (TLS, service-account identity of the machine, no key file).

## 4. Threats (version 1)

| Id | STRIDE | Threat | Defence | Verified by |
|---|---|---|---|---|
| T1 | E | A crafted serialized object sent to an RMI port runs code on the server (Java deserialization gadget chain). | Allow-list filter on every object stream (ending in `!*`), installed JVM-wide by each program before any network code, plus the RMI registry and distributed garbage collector filters; RMI ports never public. | `SerialFiltersTest` (S0, S1); `StubPassesFilterTest` and `ValueTypesPassFilterTest` (S1): what RMI really sends passes, nothing else |
| T2 | S | Someone scores in another judge's name. | Scores are signed with the judge's Ed25519 key; the server checks the signature against the key bound at enrollment. | S1, S2 tests |
| T3 | S | An attacker uses an enrollment code before the judge. | One-time codes, short validity, bound to the first public key; the organizer sees which key took each code. | S2 tests |
| T4 | T | A score is changed or deleted in the stored record. | Hash chain; anchors on Hedera; audit tool. | S5, S6 tests |
| T5 | T | The operator rewrites the whole record (drops a score and recomputes every fingerprint). | Anchors published on a topic with no admin key; judges keep the server's signed receipts. | S6 tests |
| T6 | T | A captured signed score is replayed later or in another round. | Each signed score carries a unique id, the round and a round nonce; duplicates and wrong rounds are refused. | S1, S3 tests |
| T7 | T | A judge changes the laptop's date to beat the deadline. | Only the server decides; the laptop's clock is never used for acceptance. | S1 test |
| T8 | T | Someone changes the server's date during a round. | Deadlines measured as elapsed monotonic time since the round opened. | S1 test |
| T9 | R | A judge denies having sent a score. | Signed scores in the record. | S1, S5 tests |
| T10 | R | The organizer denies having extended a round. | Extensions are records with a reason, anchored. | S4, S6 tests |
| T11 | I | A reviewed team learns who reviewed them. | Reviewer identity hidden in team-facing views and exports; visible only to the teacher's role. | S2 tests |
| T12 | I | Network eavesdropping on scores. | Private network plus TLS. | S1, S11 checks |
| T13 | D | Flooding the server with scores or heartbeats. | A malformed score (missing field, field over 64 characters, odd score id, signature of the wrong size) is refused before any lookup or write (S1); per-judge rate limits; signed heartbeats (HMAC) dropped cheaply when invalid. | `ScoringTest` (S1); S3, S4 tests |
| T14 | D | Someone spends the AI budget. | Server-side metering with caps per user, per day and in total; refusal before the call. | S8 tests |
| T15 | E | A judge calls organizer operations. | Separate remote interfaces with role checks on the server side. | S2 tests |
| T16 | I | A secret (key, password, token) lands in the repository or a log. | Secrets only in local or cloud secret storage; keys loaded by one function that never prints them; secret scan before the repository is published. | S0 ignore rules; S10 scan |
| T17 | T | A dependency or CI action is replaced by a malicious version. | Dependency versions pinned in the build; CI actions pinned by commit hash; CI token read-only. | S0 CI file |
| T18 | D | The automatic billing stop shuts the cloud machine down. | Everything is rebuilt from the repository; the record has an off-site copy. | S5 restore test |
| T19 | T | A failed disk write leaves part of a record in the file, and later scores extend a chain that no longer verifies. | After a failed write the record refuses every later write until the server restarts; at start the whole chain is checked. | `JournalTest` (S1) |
| T20 | S | The server's receipt key is swapped or damaged, so receipts can no longer be checked. | The server refuses to start when its public key file does not belong to its private key; the private key file is readable by its owner only; errors never show key content. | `ServerKeysTest` (S1) |
| T21 | E | An administration port of the cloud machine (SSH, RDP) faces the internet. | No SSH or RDP firewall rule; the machine is changed through its metadata and a reboot, and read through its serial console; the only open port is Tailscale's UDP port. | Firewall listing in the S1 evidence |
| T22 | S | A wrong enrollment list gives one code to two judges, or two codes to one judge. | The server refuses to start; the error never quotes a code. | `ServerConfigTest` (S1) |

## 4b. Failure rows (slice S1)

What can go wrong at each remote call or message, the effect, and the defence. Each row has a test or names the slice that tests it.

| Failure | Effect without a defence | Defence | Verified by |
|---|---|---|---|
| The network cuts after the server recorded a score but before the receipt arrives | The judge sends again and the score counts twice | Same score id gives the same receipt; no second record | `ScoringTest.theSameScoreSentTwiceCountsOnce` |
| The broker is down when a score is accepted | The score is lost, or the judge gets an error for a recorded score | The score is recorded first; a failed ranking message is dropped and the next one carries the full ranking | `ScoringTest.aBrokerFailureDoesNotLoseTheScore` |
| A ranking message arrives twice or late | The projector shows an older ranking | Messages carry a sequence number; older ones are ignored | `RankingBoardTest` |
| Many judges send at the same moment, and the round closes meanwhile | Lost or doubled scores; a score accepted after the close | One lock covers "is the round open" and "record it" | `ScoringTest` concurrency tests |
| The server's answer never comes (server stalled, network gone) | The judge's app waits forever | Call time limit in the judge's app, then a retry with the same score id | S3 (outbox) |
| The server restarts (a crash, or a reboot to deploy) | The ranking starts again from zero, a resent score counts twice, and screens ignore the new events because their numbers start again at 1 | At start, totals and known score ids are rebuilt from the record; a resent score gets its first receipt again; events are numbered by record position, so numbers keep growing | `ScoringTest` restart tests (S1) |
| The server restarts during a round | The round opens again with a new deadline and nonce | Round opening and its deadline written to the record and restored at start | S2 |

## 5. ASVS 5.0.0 chapters in scope

| Chapter | In scope because |
|---|---|
| V1 Encoding and Sanitization | JSON parsing, text shown in the apps and the page |
| V2 Validation and Business Logic | Score ranges, deadlines, conflicts of interest, peer-review comment rules |
| V3 Web Frontend Security | The public page |
| V4 API and Web Service | The web gateway |
| V6 Authentication | Enrollment and judge keys |
| V8 Authorization | Judge, organizer and teacher roles |
| V11 Cryptography | Ed25519, SHA-256, TLS configuration |
| V12 Secure Communication | TLS on every link |
| V13 Configuration | Secrets, filters, container settings |
| V14 Data Protection | Reviewer anonymity, comments |
| V15 Secure Coding and Architecture | Deserialization, dependencies |
| V16 Security Logging and Error Handling | No secrets in logs; record of security events |

Out of scope: V5 File Handling (no uploads), V9 Self-contained Tokens and V10 OAuth and OIDC (no token-based login), V17 WebRTC (not used). V7 Session Management is reviewed in slice S9 for the web gateway.
