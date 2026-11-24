# ADR 0007: AI helpers with cost caps enforced by our own server

**Status:** Accepted, 2026-11-24

## Context

AI can help judges write useful feedback and help organizers read the analytics, but a model's judgment is not ground truth, and paid calls can be abused.

## Decision

- Model: Gemini 3.8 Flash on Vertex AI. Google lists introductory pricing of $0.75 per million input tokens and $3.75 per million output tokens through December 31, 2026, then $1.50 and $7.50 (cloud.google.com, generative AI pricing page).
- Three helpers only (design F14): a comment-versus-score check before sending, a feedback digest per team with every sentence linked to its source comment, and a plain-words summary of computed analytics.
- AI never changes a score, a ranking or a fairness flag. It flags or drafts; a person decides.
- Every call goes through a metered client in our service (design F15): a worst-case cost check against caps in total, per day, per judge and per organizer before the call; a ledger of numbers only (tokens, cost, latency, never the text); unknown paid calls refused; one button press counted once however many calls it takes.
- The cloud machine calls Vertex AI with its own service-account identity; no key file exists.

## Alternatives rejected

A spending cap on the Vertex side: it is monthly and per project, and it cannot express per-user limits.

## Consequences

The AI part can be switched off without touching scoring. Its cost is visible in the ledger.
