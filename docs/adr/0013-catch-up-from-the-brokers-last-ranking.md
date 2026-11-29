# ADR 0013: Catch-up from the broker's last ranking

**Status:** Accepted, 2026-11-29

## Context

Every ranking event carries the whole ranking of the round. A screen that starts in the middle of a round, or comes back after a network cut or a broker restart, needs the current ranking at once, not at the next evaluation, which may be minutes away (design F6, "catch-up").

Options considered:

1. An RMI call on the score server that returns the current ranking. The projector would then need RMI and JNDI as well as JMS: a second network path to keep open, for one screen.
2. Durable subscriptions: the broker stores every missed message for each screen. That needs a persistent message store and a client id per screen, and it replays every missed ranking although only the last one matters.
3. The broker keeps the last message of the ranking topic and gives it to each new subscriber: ActiveMQ's subscription recovery policy `LastImageSubscriptionRecoveryPolicy`, with `alwaysRetroactive` set on the topic.

## Decision

Option 3, on the server's embedded broker, for `ferforge.ranking` only. In ActiveMQ 6.4.0, `Topic.addSubscription` replays the recovery policy's messages to a new non-durable subscriber when the topic is always retroactive, so no screen needs a special option.

The broker lives inside the server, and its memory restarts with it. So the server publishes the current ranking once at start, after it has rebuilt its state from the record. Screens reconnect by themselves through ActiveMQ's failover transport.

## Consequences

- A screen that starts or reconnects shows the current ranking after one message.
- The broker keeps one message, not a history: the cost does not grow with the event.
- Event numbers still follow the record, so a screen ignores a replayed ranking it already has.
- The web gateway of slice S9 subscribes the same way and gets the same catch-up.
