package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.CommandResult;

/**
 * Design F12, threat model T57 and ASVS v5.0.0-2.3.1: the organizer chooses which ranking counts,
 * once, after the round closed and after an analysis of its final scores; the choice is a record
 * and changes no score and no ranking.
 */
class RankingChoiceTest {

    private static final String HASH = "a".repeat(64);

    @TempDir
    Path dir;

    private EngineFixture f;
    private KeyPair j1;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
        j1 = f.judge("j1");
        f.openRound("R1", 600);
        assertTrue(send("team-a"));
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private boolean send(String team) {
        return f.engine.submit(f.evaluation(j1, "j1", "s-" + team, team, EngineFixture.middleMarks(), EngineFixture.goodWords())).accepted();
    }

    private void closeRound() {
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
    }

    private void analysed(boolean adjusted) {
        f.engine.noteFairnessReport("R1", HASH, f.journal.size(), adjusted);
    }

    private CommandResult choose(String ranking, String hash) {
        return f.command("choose-ranking", Map.of("roundId", "R1", "ranking", ranking, "reportHash", hash,
                "reason", "judge j1 is much harsher than the others"));
    }

    @Test
    void theChoiceIsRecordedWithItsReportAndTheOrganizersCommand() {
        closeRound();
        analysed(true);
        int based = f.journal.size();
        int published = f.published.size();
        CommandResult chosen = choose("adjusted", HASH);
        assertTrue(chosen.ok(), chosen.message());
        Journal.Entry entry = f.journal.entries().get(f.journal.size() - 1);
        assertEquals("ranking-chosen", entry.type());
        assertEquals("R1", entry.payload().get("roundId"));
        assertEquals("adjusted", entry.payload().get("ranking"));
        assertEquals(HASH, entry.payload().get("reportHash"));
        assertEquals(based, ((Number) entry.payload().get("basedOnRecords")).intValue());
        assertEquals("judge j1 is much harsher than the others", entry.payload().get("reason"));
        assertEquals("choose-ranking", ((Map<?, ?>) entry.payload().get("command")).get("name"));
        assertEquals(published, f.published.size(), "a choice changes no ranking on screen");
        assertEquals("adjusted", f.command("status", Map.of()).data().get("rankingChosen"));
    }

    @Test
    void anOpenRoundHasNoChoiceYet() {
        analysed(true);
        assertEquals("round R1 is still open", choose("raw", HASH).message());
        assertEquals("", f.command("status", Map.of()).data().get("rankingChosen"));
    }

    @Test
    void aRoundWhoseTimeIsUpCountsAsClosed() {
        f.clock.advanceSeconds(601);
        analysed(true);
        assertTrue(choose("raw", HASH).ok());
    }

    @Test
    void onlyAReportThisServerMadeForThatRoundIsAccepted() {
        closeRound();
        assertEquals("run the fairness analysis of round R1 first", choose("raw", HASH).message());
        analysed(true);
        assertEquals("that is not the fingerprint of the last analysis of round R1", choose("raw", "b".repeat(64)).message());
        assertEquals("unknown round R9", f.command("choose-ranking", Map.of("roundId", "R9", "ranking", "raw", "reportHash", HASH,
                "reason", "x")).message());
    }

    @Test
    void aReportMadeBeforeTheLastScoreIsTooOld() {
        analysed(true);
        assertTrue(send("team-b"));
        closeRound();
        assertEquals("the scores changed after that analysis; run it again", choose("raw", HASH).message());
        analysed(true);
        assertTrue(f.command("set-on-time", Map.of("teamId", "team-a", "onTime", false)).ok());
        assertEquals("the scores changed after that analysis; run it again", choose("raw", HASH).message());
        analysed(true);
        assertTrue(choose("raw", HASH).ok());
    }

    @Test
    void whatHappensInALaterRoundDoesNotAgeTheReport() {
        closeRound();
        f.openRound("R2", 600);
        analysed(true);
        assertTrue(send("team-c"), "a score of round R2");
        assertTrue(f.command("set-on-time", Map.of("teamId", "team-a", "onTime", false)).ok());
        assertTrue(choose("raw", HASH).ok(), "round R1 is closed, whatever round R2 does");
        assertEquals("", f.command("status", Map.of()).data().get("rankingChosen"), "the status is about round R2");
    }

    @Test
    void theAdjustedRankingNeedsAConnectedDesign() {
        closeRound();
        analysed(false);
        assertEquals("that analysis has no adjusted ranking (the design is not connected)", choose("adjusted", HASH).message());
        assertTrue(choose("raw", HASH).ok());
    }

    @Test
    void aRoundGetsOneChoiceAlsoAfterARestart() throws Exception {
        closeRound();
        analysed(true);
        assertTrue(choose("raw", HASH).ok());
        assertEquals("the ranking of round R1 was already chosen: raw", choose("adjusted", HASH).message());
        f.restart();
        analysed(true);
        assertEquals("the ranking of round R1 was already chosen: raw", choose("adjusted", HASH).message());
        assertEquals("raw", f.command("status", Map.of()).data().get("rankingChosen"));
    }

    @Test
    void badArgumentsAreRefusedAndNothingIsWritten() {
        closeRound();
        analysed(true);
        int before = f.journal.size();
        assertEquals("ranking must be raw or adjusted", choose("best", HASH).message());
        assertEquals("give the report's fingerprint (64 letters and digits)", choose("raw", "abc").message());
        assertFalse(f.command("choose-ranking", Map.of("roundId", "R1", "ranking", "raw", "reportHash", HASH, "reason", " ")).ok());
        assertEquals(before, f.journal.size());
    }

    @Test
    void theFairnessCommandNeedsAKnownRoundAndWritesNothing() {
        int before = f.journal.size();
        assertEquals("R1", f.command("fairness", Map.of("roundId", "R1")).data().get("roundId"));
        assertEquals("unknown round R9", f.command("fairness", Map.of("roundId", "R9")).message());
        assertEquals(before, f.journal.size());
    }
}
