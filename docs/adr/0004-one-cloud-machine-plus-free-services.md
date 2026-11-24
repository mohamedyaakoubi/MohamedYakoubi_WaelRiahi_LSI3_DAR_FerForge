# ADR 0004: One cloud machine for the servers, free services around it

**Status:** Accepted, 2026-11-24

## Context

RMI, JMS, CORBA and UDP need ports that stay open, and live updates need a process that is always running. The servers must not depend on a team member's laptop staying on.

## Decision

- The servers run in containers on one small Google Compute Engine machine, paid from student credit, in the European region nearest the team.
- The record's off-site copy lives in a free Neon PostgreSQL project; the public page is a static site on Vercel; laptops reach the machine over a Tailscale private network (free personal plan).
- The project has budget alerts and an automatic stop: a Cloud Run function removes billing from the project if real money is ever charged (budgets alone only send alerts).

## Alternatives rejected (from each provider's own pages)

- Render free web services: web traffic only, and they "spin down" after 15 minutes without traffic.
- Koyeb free instance: web first; its TCP proxy is a preview with random ports.
- Fly.io: raw TCP needs a dedicated IPv4 address at $2 a month.
- A tunnel from a laptop: it depends on the laptop staying on.

## Consequences

One machine to secure and rebuild; its setup is kept as code in the repository so it can be rebuilt quickly. The automatic stop can shut the machine down, which is why the record has an off-site copy (threat model T18).
