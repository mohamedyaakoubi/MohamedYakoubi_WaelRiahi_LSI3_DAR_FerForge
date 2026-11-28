package tn.fss.ferforge.server.core;

/** An organizer command refused for a reason the organizer can act on: an answer, never a crash. */
final class Refusal extends RuntimeException {

    Refusal(String reason) {
        super(reason, null, false, false); // a refusal is an answer: no stack trace to build
    }
}
