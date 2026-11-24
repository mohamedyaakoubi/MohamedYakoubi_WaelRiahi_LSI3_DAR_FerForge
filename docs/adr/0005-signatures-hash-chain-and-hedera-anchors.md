# ADR 0005: Signed scores, a hash chain, and anchors on the Hedera testnet

**Status:** Accepted, 2026-11-24

## Context

Judges, teams and the teacher do not run the servers; the organizers do. A database run by the organizers cannot prove to outsiders that it was not rewritten.

## Decision

1. Judges sign each score with an Ed25519 key created on their own laptop; the server keeps only public keys.
2. Every accepted score and round event is appended to a hash chain (each record holds the SHA-256 fingerprint of the previous one).
3. Every few seconds and at each round opening and closing, the latest fingerprint is published to a Hedera Consensus Service topic on the testnet. The topic is created without an admin key, so nobody can update or delete it, and only fingerprints are published, never scores or names.

## Why Hedera's testnet

- Hedera's fee page states that the fee schedule is identical on mainnet and testnet and that testnet fees are paid in freely available test HBAR (docs.hedera.com, network fees page); a Consensus Service message costs $0.0008 on mainnet.
- Each message receives a consensus timestamp from the network, an outside record of time (see ADR 0006).
- The official Java SDK (`com.hedera.hashgraph:sdk`) is maintained.

## Limits

- Anchors prove that the record was not rewritten after they were published; they do not prove that a judge's opinion was fair.
- They do not prove that the server received every score that was sent. Signed receipts given to judges cover that case.
- The testnet can be reset by its operators; the audit then relies on the anchors saved with the record and on the receipts.

## Consequences

The audit tool checks fingerprints, signatures and anchors. Anchoring runs outside the scoring path, so a slow or unavailable ledger never delays a score.
