package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;

/**
 * F1: the organizer finishes an event and starts the next on the same server. The end is an entry
 * in the record, so nothing is erased; the server's view moves on, and the ended event's codes,
 * judges and rounds stay out of the next one, also after a restart.
 */
class EventLifecycleTest {

    @TempDir
    Path dir;

    private EngineFixture f;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private CommandResult end(String reason) {
        return f.command("end-event", Map.of("reason", reason));
    }

    private CommandResult createSecond() {
        return f.command("create-event", Map.of("eventId", "e2", "title", "Second event",
                "teams", List.of(Map.of("id", "team-a", "name", "Other A", "onTime", true)), "grid", EngineFixture.juryGrid()));
    }

    @Test
    void anEndedEventLeavesItsRecordAndMakesRoomForTheNext() {
        int before = f.journal.size();
        CommandResult ended = end("peer review done");
        assertTrue(ended.ok(), ended.message());
        assertEquals(before + 1, f.journal.size(), "one entry, nothing removed");
        var last = f.journal.entries().get(f.journal.size() - 1);
        assertEquals("event-ended", last.type());
        assertEquals("e1", last.payload().get("eventId"));
        assertEquals("peer review done", last.payload().get("reason"));
        assertEquals("", f.engine.roundView().roundId());
        CommandResult second = createSecond();
        assertTrue(second.ok(), second.message());
        assertEquals("test-jury", f.engine.roundView().grid().id());
    }

    @Test
    void aSecondEventIsRefusedUntilTheFirstEnds() {
        assertEquals("an event already exists; finish it first (end-event)", createSecond().message());
    }

    @Test
    void anOpenRoundMustBeClosedFirstAndAReasonIsNeeded() {
        f.judge("j1");
        f.openRound("R1", 600);
        assertEquals("round R1 is still open; close it first", end("done").message());
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertEquals("reason must be a line of 1 to 200 characters", end(" ").message());
        assertTrue(end("done").ok());
    }

    @Test
    void theEndedEventsCodesAndJudgesStopWorking() {
        String unused = f.issue("j-unused").get("j-unused");
        KeyPair j1 = f.judge("j1");
        assertTrue(end("done").ok());
        assertTrue(createSecond().ok());
        EnrollResult late = f.engine.enrollJudge(unused, EngineFixture.pub(Ed25519Keys.generate()), "test");
        assertFalse(late.accepted(), "an ended event's code is not accepted");
        assertTrue(f.engine.judgeIds().isEmpty(), "no judge of the ended event is enrolled in the next");
        f.openRound("R2", 600);
        var score = f.evaluation(j1, "j1", "s1", "team-a", Map.of("innovation", 50, "pitch", 50), EngineFixture.goodWords());
        assertFalse(f.engine.submit(score).accepted(), "an ended event's judge cannot score the next");
    }

    @Test
    void roundIdsStayUniqueAcrossEventsAndTheNextFreeOneIsSuggested() {
        f.openRound("R1", 600);
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertTrue(end("done").ok());
        assertTrue(createSecond().ok());
        assertEquals("R2", f.command("status", Map.of()).data().get("nextRoundId"));
        assertEquals("round id R1 was already used in this record; use R2",
                f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600)).message());
        assertEquals("unknown round R1", f.command("fairness", Map.of("roundId", "R1")).message(),
                "an ended event's round is out of the next event's results");
    }

    @Test
    void screensAreToldTheEventEnded() {
        f.openRound("R1", 600);
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertTrue(end("done").ok());
        assertEquals("", f.lastRanking().roundId());
        assertTrue(f.lastRanking().rows().isEmpty());
    }

    @Test
    void aRestartRemembersTheEndAndTheNextEvent() throws Exception {
        KeyPair j1 = f.judge("j1");
        f.openRound("R1", 600);
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertTrue(end("done").ok());
        assertTrue(createSecond().ok());
        f.restart();
        assertEquals("Second event", f.command("status", Map.of()).data().get("event"));
        assertTrue(f.engine.judgeIds().isEmpty());
        assertEquals("R2", f.command("status", Map.of()).data().get("nextRoundId"));
        f.openRound("R2", 600);
        var score = f.evaluation(j1, "j1", "s2", "team-a", Map.of("innovation", 50, "pitch", 50), EngineFixture.goodWords());
        assertFalse(f.engine.submit(score).accepted(), "after a restart too, the ended event's judge cannot score");
    }
}
