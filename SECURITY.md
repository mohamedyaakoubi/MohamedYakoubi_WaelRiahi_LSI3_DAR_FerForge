# Security policy

## Reporting a problem

Please do not open a public issue for a security problem.

- Use GitHub's private report: the **Security** tab of this repository, then **Report a vulnerability**.
- If that button is not there, open an issue that only says you have a security problem to report, with no details, and we will answer with a private contact.

Say what you found, how to reproduce it, and what an attacker could do with it. We answer within 7 days. A problem of high or critical severity in a library the running system uses is fixed, or shown not to apply, within 7 days.

## Supported versions

Only the `main` branch is supported. The system runs on the Hedera **testnet** only, whose coins have no value.

## How the system defends itself

Every row below links to the threat model, where each threat has its defence and the test that proves it.

| Layer | What it does | Threat model |
|---|---|---|
| Who sent it | Every score, heartbeat, organizer command and web review is signed with Ed25519 (a digital signature method). A judge's key is bound once, with a one-time code of about 118 random bits, stored only as a SHA-256 fingerprint. | T15, T23, T60 |
| Fake server | The judge app keeps the server's key from enrollment ("trust on first use") and refuses receipts signed by any other key. | T33 |
| Tampering | Each record entry holds the fingerprint of the one before it (a hash chain). The latest fingerprint is published on the Hedera testnet, a public ledger, so even a rebuilt chain fails the audit. | T43, T50 |
| Time tricks | Deadlines are measured on the server's monotonic clock (a clock that only moves forward). A laptop's clock is never trusted. | T7, T8 |
| Java deserialization | Every object stream passes an allow-list filter that ends by refusing everything else (`!*`). The RMI registry and the distributed garbage collector keep the JDK's own filters. | T1 |
| Exposure | RMI, JMS, CORBA and UDP ports are open on the private network only (Tailscale, which encrypts with WireGuard). Browsers reach one program, the web gateway, through an outbound Cloudflare tunnel. Every link that leaves the private network uses TLS. | T12, T21 |
| Forged rankings | Only the server's own publisher may send on the broker's event topics; its password is made at random at each start. | T77 |
| Floods | Limits per address on heartbeats (5 a second) and failed enrollments, a call allowance per judge, limits on web connections, and broker memory limits so a stuck screen never holds up scoring. | T40, T76, T86 |
| Spending | Every AI call is checked against its worst-case cost and refused above $30 in total, $5 a day, $0.75 per judge or $3 for the organizer. AI never changes a score or a ranking. | T70 |
| Secrets | Keys load in one place and are never printed. Codes go to an owner-only file, never to the screen or a log. The whole Git history was scanned with gitleaks. | T16, T17 |

## Accepted risks

These are written down on purpose, with their reasons, in the [threat model](docs/threat-model.md) and in [decision record 0020](docs/adr/0020-the-private-network-carries-rmi-and-jms-without-tls.md):

- RMI and JMS have no TLS of their own. They travel inside WireGuard between machines, and every message that matters is signed end to end.
- The hop between the score server, the CORBA bridge and the Python service stays inside the cloud machine, with no TLS and no service login.
- The time of each evaluation is public. In a small round this can hint at a reviewer's own team, never at the person.
- Enrollment codes have about 118 random bits, under the 128 that ASVS 11.5.1 asks for.

## The checks behind this

The project follows OWASP ASVS 5.0.0 at Level 2. The full list of threats (STRIDE), failure rows, ASVS requirements and the test for each is in [docs/threat-model.md](docs/threat-model.md).
