# Fer forgé

A distributed jury system for hackathons, project defences and peer reviews. Judges score teams from their own laptops, every screen shows the ranking a moment later, and nobody, the organizers included, can change or drop a score afterwards without the audit showing where.

Mini project of the course *Développement d'applications réparties* (LSI 3, Faculté des Sciences de Sfax, 2026-2027).

> Status: in progress. This README grows with each build slice; setup and launch instructions arrive with the first runnable slice.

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

## Team

| Member | Main areas |
|---|---|
| Mohamed Yakoubi | Score server (RMI, JNDI), signatures and record, ledger anchoring, judge and organizer apps, AI helpers, deployment |
| Wael Riahi | Messaging (JMS), presence (UDP), web gateway and public page, projector, judge bots, CORBA bridge, fairness analysis |
