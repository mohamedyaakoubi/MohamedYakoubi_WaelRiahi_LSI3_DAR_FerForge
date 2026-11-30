# ADR 0015: Heartbeats signed with the judge's own key, dated by the server

**Status:** Accepted, 2026-11-30

## Context

Design F7 asks each judge's laptop to send a heartbeat every 2 seconds over UDP, so the organizer sees who is online. The first version of the design (section 6) and threat row T13 named a heartbeat with the laptop's monotonic milliseconds and an HMAC (a check value made with a secret key).

Two problems with that first version:

- An HMAC needs a secret shared by the judge and the server. The server would hold every judge's secret, and anyone who read them could make an absent judge look present.
- The laptop's milliseconds are a time from the client. The server's clock decides every time (ADR 0006, constraint 10), so a time from the laptop has no use.

Options considered:

1. HMAC with a secret for each judge, handed out at enrollment.
2. An Ed25519 signature made with the judge's own key, the one already bound at enrollment.
3. No check: trust the private network.

## Decision

Option 2.

- A heartbeat is the canonical JSON form of `{type: heartbeat, judgeId, seq}` with its Ed25519 signature: at most 512 bytes, sent to UDP port 9876 on the private network.
- It carries no time from the laptop. The server dates each heartbeat when it arrives, with its own monotonic clock.
- The sequence number only has to grow. The app uses the larger of "last number + 1" and its clock in milliseconds, so the numbers keep growing within one run whatever the clock does, and across restarts while the clock does not go back.
- The server runs the cheapest check first: size, rate per address (at most 5 packets a second), format, known judge, a new number, and only then the signature. Each dropped heartbeat is counted by reason, and the organizer sees the counts (threat rows T38 to T40).
- A judge is online when its last heartbeat is less than 6 seconds old: three heartbeats must be lost before it shows "away".
- Presence is live state. It is kept in the server's memory, published every 2 seconds on the JMS topic `ferforge.presence` (the broker keeps the last message, as in ADR 0013) and never written to the record (T41).

## Consequences

- The server holds no secret that could fake presence; it uses the public keys it already keeps for evaluations.
- Each accepted heartbeat costs one signature check: 15 a second for 30 judges. Junk packets are dropped by the cheap checks before that.
- A heartbeat captured on the network cannot keep a judge "online" later, because its number is no longer new (T39).
- A judge whose laptop clock is set back, and who then restarts the app, looks away until the clock passes the last number the server saw. This is accepted: taking a lower number again would let a captured heartbeat be replayed, and presence does not change any score (threat model, section 4g).
- Presence is empty after a server restart and fills again with the next heartbeats, within 2 seconds.
