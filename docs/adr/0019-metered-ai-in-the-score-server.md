# ADR 0019: The metered AI client is in the score server, and judges poll for its answer

**Status:** Accepted, 2026-12-06

## Context

F14 asks for AI helpers that only flag or draft, and F15 for spending caps enforced by our own server. The first design put the model's client in the Python fairness service, behind CORBA. Two facts speak against that:

- The caps are per judge, so they need to know who is asking. Only the score server can check a judge's signature, the open round and its grid.
- With thinking at its high level, the model can take longer to answer than a remote call may last (15 s on our RMI clients).

## Decision

- **Place.** The model's client, the caps and the cost ledger are in the Java score server (`server.ai`). The Python service keeps the statistics only and needs no access to the model.
- **Caps before the call.** The call's worst case (its prompt, plus every output token it may use) is set aside and checked against the caps in total, per day, per judge and for the organizer. The real cost then replaces it. A failed call counts at its worst case, because it may have been billed. The library's automatic retries are turned off, since each retry could be another paid call that the ledger does not see.
- **A separate remote service.** `AiService` is apart from `ScoreService`, so scoring does not depend on it.
- **Ask, then ask again.** The judge's app sends a signed request and gets "working" at once. It repeats the same request each second until the answer is there. A request is recognised by the fingerprint of its signed content, so a repeat is never a second paid call.
- **No key.** The server signs in as the cloud machine's own account, whose role for the model holds one permission: to call it.

## Consequences

- One place decides who may spend and how much, and it is tested without the network.
- The score server gains Google's client library, so its image is larger.
- The ledger is written when a call ends. If the server is killed during a call, that call's cost is missing from the ledger. At most eight judges' checks run at once, which bounds the loss.
- Answers are kept in memory only. After a restart, a repeated request is a new paid call.

## What this does not cover

The caps limit what our server spends. They do not limit other uses of the same cloud project; its budget alerts and the automatic billing stop do that.
