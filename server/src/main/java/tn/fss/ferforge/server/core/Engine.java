package tn.fss.ferforge.server.core;

import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.messaging.RankingEvent;

/**
 * The event's single entry point (design F1 to F5, F8, F10, F21). Each public method that checks
 * or changes the event is synchronized: one lock covers every check and the change it allows, so no evaluation is
 * accepted after the close and none is counted twice (ASVS v5.0.0-2.3.3, 2.3.4). The work is done
 * by one class per job: {@link Enrollment}, {@link OrganizerCommands}, {@link EventState},
 * {@link Scoring} and {@link Ranking}, which are only reached through this lock.
 * The two lookups for presence are the exception: they only read the enrolled judges' keys, from a
 * concurrent map, so a slow disk write of a score never delays a heartbeat.
 *
 * <p>Every change is written to the record before it is applied, and the whole state is rebuilt
 * from the record at start, so a restart forgets nothing. Record entries: {@code organizer-enrolled},
 * {@code event-created}, {@code code-issued}, {@code code-revoked}, {@code judge-enrolled},
 * {@code team-on-time}, {@code round-opened}, {@code round-extended}, {@code round-closed},
 * {@code round-resumed}, {@code score}, {@code ranking-chosen}, {@code digest-approved}, {@code event-ended}, and in the main space {@code space-created}.
 * An ended event stays in the record; only the server's view moves on to the next event.
 */
public final class Engine {

    private final Journal journal;
    private final String serverPublicKey;
    private final Enrollment enrollment;
    private final EventState state;
    private final Scoring scoring;
    private final Ranking ranking;
    private final RankingChoices choices;
    private final Digests digests;
    private final OrganizerCommands commands;
    private final SpaceRegistry spaces; // null except in the main space

    public Engine(Journal journal, FeedbackStore feedback, Clock clock, KeyPair serverKeys, String organizerCodeHash,
                  Consumer<RankingEvent> publisher) {
        this(journal, feedback, DigestBook.inMemory(), clock, serverKeys, organizerCodeHash, publisher);
    }

    public Engine(Journal journal, FeedbackStore feedback, DigestBook digestBook, Clock clock, KeyPair serverKeys,
                  String organizerCodeHash, Consumer<RankingEvent> publisher) {
        this(journal, feedback, digestBook, clock, serverKeys, organizerCodeHash, publisher, null);
    }

    /** {@code spaces} is given to the main space's engine only: its organizer creates the other spaces. */
    public Engine(Journal journal, FeedbackStore feedback, DigestBook digestBook, Clock clock, KeyPair serverKeys,
                  String organizerCodeHash, Consumer<RankingEvent> publisher, SpaceRegistry spaces) {
        RecordWriter record = new RecordWriter(journal, clock);
        this.journal = journal;
        this.serverPublicKey = Ed25519Keys.encodePublic(serverKeys.getPublic());
        this.enrollment = new Enrollment(record, clock, organizerCodeHash);
        this.state = new EventState(record, clock);
        this.ranking = new Ranking(state, publisher);
        this.scoring = new Scoring(record, feedback, clock, serverKeys.getPrivate(), state, enrollment, ranking);
        this.choices = new RankingChoices(record, journal, state);
        this.digests = new Digests(record, journal, state, feedback, digestBook);
        this.spaces = spaces;
        this.commands = new OrganizerCommands(enrollment, state, scoring, ranking, choices, digests, clock, record, spaces);
        replay();
    }

    public synchronized EnrollResult enrollOrganizer(String code, String publicKey, String host) {
        return enrollment.enrollOrganizer(code, publicKey, host);
    }

    /** Whether this space issued the code: the server sends a judge's enrollment to the space that did. */
    public synchronized boolean issuedCode(String code) {
        return enrollment.issued(code);
    }

    /** Whether the code opens this space's organizer role. */
    public synchronized boolean isOrganizerCode(String code) {
        return enrollment.organizerCode(code);
    }

    public synchronized EnrollResult enrollJudge(String code, String publicKey, String host) {
        return enrollment.enrollJudge(code, publicKey, host);
    }

    public synchronized CommandResult run(SignedCommand command) {
        return commands.run(command);
    }

    /** The last fairness report of a round: the only one a ranking choice may cite (threat model T57). */
    public synchronized void noteFairnessReport(String roundId, String reportHash, long basedOnRecords, boolean adjustedKnown) {
        choices.noteReport(roundId, reportHash, basedOnRecords, adjustedKnown);
    }

    /** The comments a feedback digest is drafted from (design F14 b); refused for an open or unknown round. */
    public synchronized Map<String, String> digestComments(String roundId, String teamId) {
        return digests.input(roundId, teamId).comments();
    }

    /** How long the record is: a draft made now is valid until the team gets a new evaluation. */
    public synchronized long recordSize() {
        return journal.size();
    }

    public synchronized void noteDigestDraft(String roundId, String teamId, List<Map<String, String>> sentences, long basedOnRecords) {
        digests.noteDraft(roundId, teamId, sentences, basedOnRecords);
    }

    public synchronized Receipt submit(SignedScore score) {
        return scoring.submit(score);
    }

    public synchronized RoundView roundView() {
        return state.view(serverPublicKey);
    }

    /** The key a judge enrolled with, for checking its heartbeats (design F7). Takes no lock. */
    public Optional<String> publicKeyOf(String judgeId) {
        return enrollment.judge(judgeId).map(Enrollment.Judge::publicKey);
    }

    /** The ids of the judges who enrolled, for the presence picture. Takes no lock. */
    public Set<String> judgeIds() {
        return enrollment.judgeIds();
    }

    /**
     * Publishes the current round's ranking once, numbered after the last record entry. The server
     * calls it at start: the broker lives in the server and forgets its last message when the server
     * restarts, so this is what a reconnecting screen catches up from (ADR 0013).
     */
    public synchronized void publishCurrentRanking() {
        Round round = state.round();
        if (round != null) {
            ranking.publish(journal.size() - 1, scoring.totalsOf(round.id()));
        }
    }

    /** Rebuilds the whole state from the record; the record is the only source of truth. */
    private void replay() {
        for (Journal.Entry e : journal.entries()) {
            Map<String, Object> p = e.payload();
            state.noteTime(e.serverMillis());
            if (p.get("seq") instanceof Number n) {
                commands.noteSeq(n.longValue());
            }
            switch (e.type()) {
                case "organizer-enrolled" -> enrollment.replayOrganizer(p);
                case "event-created" -> state.replayEventCreated(p);
                case "event-ended" -> {
                    state.replayEventEnded();
                    enrollment.endEvent();
                }
                case "code-issued" -> enrollment.replayIssued(p);
                case "code-revoked" -> enrollment.replayRevoked(p);
                case "judge-enrolled" -> enrollment.replayEnrolled(p);
                case "team-on-time" -> state.replayTeamOnTime(p);
                case "round-opened" -> state.replayRoundOpened(p);
                case "round-extended" -> state.replayRoundExtended(p);
                case "round-closed" -> state.replayRoundClosed();
                case "round-resumed" -> { } // informative: the time left is always computed from the opening
                case "score" -> scoring.replay(p, e);
                case "ranking-chosen" -> choices.replay(p);
                case "digest-approved" -> digests.replay(p);
                case "space-created" -> {
                    if (spaces == null) {
                        throw new IllegalStateException("a space-created entry outside the main space at position " + e.position());
                    }
                    spaces.open((String) p.get("spaceId"), (String) p.get("title"), (String) p.get("organizerCodeHash"));
                }
                default -> throw new IllegalStateException("unknown record type " + e.type() + " at position " + e.position());
            }
        }
        state.finishReplay();
    }
}
