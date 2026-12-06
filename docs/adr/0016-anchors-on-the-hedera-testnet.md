# ADR 0016: Anchors on a Hedera testnet topic, checked through the public mirror node

**Status:** Accepted, 2026-12-06

## Context

The record is a hash chain (ADR 0005), and the audit tool checks it with no secret (S5). A chain proves that no record was changed inside it, but not that the whole chain was not rebuilt: someone holding the server's disk could forge an enrollment, then rebuild every fingerprint after it (threat model T45, T50). Only a copy of an earlier fingerprint, kept where nobody of the event can change it, shows such a rewrite. F11 asks for that copy on the Hedera testnet (constraint 9: testnet only, never mainnet; only fingerprints, never scores or names).

Options considered:

1. A Python side process using hiero-sdk-python, which the team already used in another project.
2. The Java SDK (hiero-sdk-java) inside the score server.
3. A daily fingerprint in a public Git repository.

## Decision

Option 2, with these rules:

- **The topic.** Created once (`AnchorTopicCli`) with no admin key and one submit key, made for this purpose and kept in an owner-only file. Nobody, the organizer included, can change or delete the topic or post to it without that key. Checked from outside on the live topic: the mirror node shows `admin_key` null and our submit key; a message signed with a stranger's key is refused (`ops` proof, slice S6 evidence).
- **The message.** Canonical JSON `{type: anchor, event, position, head}`: the event's name, a record position and that record's fingerprint, nothing else. At most 1024 bytes and sent with `setMaxChunks(1)`, because the SDK splits longer messages into chunks without a word (read in hiero-sdk-java 2.79.0's source).
- **When.** At most every 10 seconds while the record grows, and at once after a round opens, is extended or closes. One anchor covers every record before it. The worker runs after the receipts on its own thread, so judges never wait for the ledger; after a failure it waits 1 s, doubling up to 60 s.
- **Keys.** Loaded only from their DER form, which carries their type: the paying account's key is ECDSA secp256k1, the submit key Ed25519. The SDK's `PrivateKey.toString()` returns the whole key, so keys are never put into text, a log or an error.
- **The audit.** `--anchors TOPIC --event NAME` reads the topic and its messages from the public testnet mirror node and compares each anchor with the record at its position. A mismatch means the record changed after the anchor's consensus time; an anchor beyond the end means records were removed; records after the last anchor are "not anchored yet", not wrong.

Option 1 adds a second process and language for one call; option 3 has no outside clock and the repository's owner could rewrite it.

## Consequences

- A rewrite of the record before the last anchor is visible to anyone, with the ledger's time as evidence.
- The server needs the Hedera SDK and gRPC (a larger image) and outbound access to the testnet nodes.
- From the organizer's PC, two of the first connections to testnet nodes failed (nodes 0.0.7 and 0.0.5, "Failed to connect") although their ports answered; the next tries passed. The worker's retries cover this; the anchor gap is reported, never hidden.
- The testnet can be reset by its operators; anchors are evidence for this event's life, not forever. Mainnet is out of scope (constraint 9).

## What this does not prove

The anchors show that the record has not changed since each anchor. They do not show that a score was right when it was written, which the judges' signatures and the peer-review rules cover, nor that the server accepted every score a judge sent, which the judges' receipts cover.
