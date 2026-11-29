# ADR 0014: An outbox on the judge's laptop, until a verified receipt

**Status:** Accepted, 2026-11-29

## Context

A judge presses send at the end of an evaluation. At that moment the network or the server may be down: a cut in the room, a server restart. Design F5 asks that unsent evaluations wait on the laptop and leave when the network returns, that a duplicate counts once, and that a late one is refused, with the app saying so before the deadline.

Options considered:

1. Send at once and show an error on failure: the judge must try again by hand, and may give up or type everything again.
2. Keep unsent evaluations in memory and retry: they are lost if the app closes or the laptop restarts.
3. Keep each signed evaluation in a file on the laptop until the server's receipt is verified, and retry in the background.

## Decision

Option 3.

- The evaluation is signed once, when the judge presses send, with the round's nonce. The outbox keeps that signed form, so a retry sends the same evaluation with the same id, which the server counts once (it returns the first receipt again).
- The outbox is one JSON file next to the judge's key, readable only by its owner, and replaced in one rename, so it is never half written.
- Retries wait 1 s, then twice as long each time up to 30 s, with a random part, so judges do not all resend at the same moment after a cut.
- An evaluation counts as received only when its receipt verifies with the server key pinned at enrollment. Its words then leave the file; the receipt stays as the judge's proof.
- One evaluation per team and round: the app does not create a second one while the first waits or after it was received.

## Consequences

- Closing the app loses nothing: the outbox is sent at the next start.
- A server restart is a short wait for the judge, not a lost evaluation: the app looks the service up again.
- The words of a waiting evaluation sit on the laptop, in a file only its owner can read, until the receipt arrives.
- The app must show each evaluation's state clearly, and warn while one is still waiting near the deadline.
