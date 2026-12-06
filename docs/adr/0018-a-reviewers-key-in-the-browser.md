# ADR 0018: A reviewer's key in the browser

**Status:** Accepted, 2026-12-06

## Context

Peers review other teams on the web page and install nothing (design F21). The server accepts an evaluation only with the reviewer's own Ed25519 signature (F4, threat model T2), and the audit checks that signature again. So the web needs an answer to "who is this reviewer?" that keeps the signature meaningful. The same question comes back when a team wants to read the comments written about it (ADR 0012).

Options considered:

1. The gateway keeps a key for each reviewer and signs for them after a login. Simple for the browser, but the only part that faces the internet could then sign in anyone's name, and a signature would prove nothing.
2. A session (a cookie or a token) after the one-time code, and evaluations without a signature of their own. The server would need a second, weaker way to accept an evaluation.
3. The browser makes the key and signs, like the judge's app. This needs Ed25519 in the browser's own cryptography (WebCrypto).
4. The same as 3, with a JavaScript library in place of WebCrypto. It works in older browsers, but the private key is then plain data that any script on the page can read.

MDN's compatibility data (version 8.1.12, read 2026-12-06) lists Ed25519 for creating keys, signing, checking and exporting in Chrome and Edge from 137, Firefox from 129, Safari from 17 and Samsung Internet from 30.

## Decision

Option 3.

- The reviewer types the one-time code from the organizer. The browser creates an Ed25519 key pair whose private half is *non-extractable* (the page can sign with it, no script can read it), keeps it in IndexedDB (the browser's storage for this page), and only then sends the code with the public half.
- The gateway passes the code and the public key to the server, and later each signed evaluation, unchanged, over the same remote interface the judge's app uses. The server needs no new rule and no new method.
- The page signs the same bytes as the Java programs: canonical JSON. One file of cases, `web/test/canonical-cases.json`, is checked by the Java tests and by the page's tests.
- The page pins the server's key at enrollment and checks each receipt with it, as the judge's app does (T33).
- There is no session, no cookie and no password. To read comments, the browser signs a challenge that the gateway gives out, valid once and for 60 seconds. The gateway checks the signature with the key in the record. The reviewer's code named their own team, so the gateway answers with that team's comments only, once the round is closed.

## Consequences

- The gateway cannot make up or change an evaluation, even if someone takes it over. It could hold one back; the reviewer would then have no valid receipt. A taken-over page host is a different matter: it could serve a page that signs something other than what it shows.
- A reviewer uses one browser. If its storage is cleared, the key is gone and the code is used: the organizer issues a new code under a new reviewer id.
- If the answer to an enrollment is lost, the page tries again with the same key, and the server gives the same answer.
- A browser without Ed25519 shows the ranking and the audit, and says which browsers can sign.
- A team with no enrolled reviewer (a jury event) cannot read its comments on the page.
