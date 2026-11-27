# ADR 0012: Comments kept apart from the record, their fingerprint inside it

**Status:** Accepted, 2026-11-27

## Context

The record is meant to be audited by anyone: every entry is chained by fingerprint, and the chain head is anchored on the Hedera testnet (ADR 0005). Peer review adds words to each evaluation: a comment per criterion, a two-part final comment, a reason for each bonus box. Those words are feedback for one team. Putting them in the record would show every team's feedback to every reader of the record. Leaving them out entirely would let anyone change a comment unseen.

Options considered:

1. Words in the record, in clear text: auditable, but every team reads every other team's feedback.
2. Words in the record, encrypted: private, but every auditor and every team then depends on keys the server holds.
3. Words in a separate store, with their SHA-256 fingerprint in the record and covered by the judge's signature.

## Decision

Option 3.

- The judge signs the ids, the marks, the ticked bonus boxes and the fingerprint of the words (`ScorePayload`).
- The server writes the words to `feedback.jsonl`, flushed to disk, before it writes the record entry, so a record entry never points to missing words.
- When the server starts, each stored text must match the fingerprint in the record; a missing or changed text stops the start (threat model T27).
- Team-facing views show a team its own feedback, without judge ids (slice S9).

## Consequences

- Anyone can verify the chain, the marks and every judge's signature from the record alone.
- A changed comment no longer matches its signed fingerprint, so it is caught.
- The feedback store must be backed up with the record (slice S5): losing it does not break the chain, but the server refuses to start until the words are restored.
