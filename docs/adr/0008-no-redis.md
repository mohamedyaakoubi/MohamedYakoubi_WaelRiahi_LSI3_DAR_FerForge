# ADR 0008: No Redis

**Status:** Accepted, 2026-11-24

## Context

A cache or shared store such as Redis is often added to live systems.

## Decision

Not used. One score server holds the live ranking in memory; JMS already delivers every event to every screen; duplicate scores are refused by their unique id in the record.

## Why

A second copy of the state can drift from the record and is one more service to secure. Redis earns its place when several copies of a server must share state, for example WebSocket servers on several instances; here one gateway on the cloud machine serves the browsers.

## If this is ever revisited

Revisit only if the web gateway has to run as several instances at once.
