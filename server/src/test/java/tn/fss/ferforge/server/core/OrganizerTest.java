package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.messaging.RankingEvent;

/** F1 and threat model T11, T15, T24 (ASVS v5.0.0-6.3.2, 8.2.1, 8.3.1): only the organizer runs the event. */
class OrganizerTest {

    @TempDir
    Path dir;

    private EngineFixture f;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir);
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    @Test
    void nothingRunsBeforeTheOrganizerEnrolls() {
        assertEquals("no organizer yet", f.command("status", Map.of()).message());
    }

    @Test
    void theBootstrapCodeBindsOneOrganizerKey() {
        KeyPair other = Ed25519Keys.generate();
        assertEquals("unknown or used code", f.engine.enrollOrganizer("WRONG-CODE", EngineFixture.pub(f.organizer), "a").reason());
        assertTrue(f.engine.enrollOrganizer(EngineFixture.ORGANIZER_CODE, EngineFixture.pub(f.organizer), "a").accepted());
        assertEquals("unknown or used code",
                f.engine.enrollOrganizer(EngineFixture.ORGANIZER_CODE, EngineFixture.pub(other), "a").reason());
        assertTrue(f.engine.enrollOrganizer(EngineFixture.ORGANIZER_CODE, EngineFixture.pub(f.organizer), "a").accepted());
    }

    @Test
    void aCommandSignedByAnyOtherKeyIsRefused() {
        f.organizer();
        SignedCommand forged = CommandPayload.sign(Ed25519Keys.generate().getPrivate(), "status", Map.of(), 1);
        assertEquals("bad signature", f.engine.run(forged).message());
        assertEquals("malformed command", f.engine.run(new SignedCommand(null, "{}", 2, new byte[64])).message());
    }

    @Test
    void aCommandNumberWorksOnlyOnce() {
        f.organizer().event(EngineFixture.peerGrid());
        SignedCommand open = CommandPayload.sign(f.organizer.getPrivate(), "open-round",
                Map.of("roundId", "R1", "durationSeconds", 600), 50);
        assertTrue(f.engine.run(open).ok());
        SignedCommand sameNumber = CommandPayload.sign(f.organizer.getPrivate(), "close-round", Map.of("roundId", "R1"), 50);
        assertEquals("command number already used", f.engine.run(sameNumber).message());
        SignedCommand older = CommandPayload.sign(f.organizer.getPrivate(), "close-round", Map.of("roundId", "R1"), 49);
        assertEquals("command number already used", f.engine.run(older).message());
    }

    @Test
    void theSameLastCommandSentAgainChangesNothing() {
        f.organizer().event(EngineFixture.peerGrid());
        SignedCommand open = CommandPayload.sign(f.organizer.getPrivate(), "open-round",
                Map.of("roundId", "R1", "durationSeconds", 600), 10);
        CommandResult first = f.engine.run(open);
        int size = f.journal.size();
        assertEquals(first, f.engine.run(open));
        assertEquals(size, f.journal.size());
    }

    @Test
    void anEventIsCreatedOnce() {
        f.organizer().event(EngineFixture.peerGrid());
        assertEquals("an event already exists; finish it first (end-event)", f.command("create-event", Map.of("eventId", "e2", "title", "Again",
                "teams", EngineFixture.teams(), "grid", EngineFixture.peerGrid())).message());
    }

    @Test
    void aBrokenGridIsRefusedWithTheExactProblem() {
        f.organizer();
        Map<String, Object> grid = new java.util.LinkedHashMap<>(EngineFixture.peerGrid());
        grid.put("criteria", List.of(EngineFixture.criterion("idea", 10, 3)));
        assertEquals("grid: the step of idea does not divide its maximum", f.command("create-event",
                Map.of("eventId", "e1", "title", "T", "teams", EngineFixture.teams(), "grid", grid)).message());
    }

    @Test
    void missingOrMistypedArgumentsAreRefusalsNotCrashes() {
        f.organizer();
        assertEquals("an argument is missing or has the wrong type",
                f.command("create-event", Map.of("eventId", "e1", "title", "T", "teams", EngineFixture.teams())).message());
        f.event(EngineFixture.peerGrid());
        assertEquals("duration in seconds must be a whole number from 10 to 2592000",
                f.command("open-round", Map.of("roundId", "R1", "durationSeconds", "600")).message());
        assertEquals("unknown command", f.command("delete-everything", Map.of()).message());
        assertEquals("arguments are not a JSON object",
                f.engine.run(CommandPayloadForTests.signRaw(f.organizer, "status", "not json", ++f.seq)).message());
    }

    @Test
    void statusCountsCodesJudgesAndMissingEvaluations() {
        f.organizer().event(EngineFixture.peerGrid());
        KeyPair judge1 = f.judge("judge-1");
        f.judge("judge-2");
        f.openRound("R1", 600);
        f.engine.submit(f.evaluation(judge1, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        Map<String, String> status = f.command("status", Map.of()).data();
        assertEquals("Test event", status.get("event"));
        assertEquals("2", status.get("judgesEnrolled"));
        assertEquals("R1", status.get("round"));
        assertEquals("true", status.get("roundOpen"));
        assertEquals("1", status.get("evaluations"));
        assertEquals("5", status.get("missing")); // 2 judges x 3 teams, minus the one done
    }

    @Test
    void theOrganizerAndItsLastNumberSurviveARestart() throws Exception {
        f.organizer().event(EngineFixture.peerGrid());
        long used = f.seq;
        f.restart();
        SignedCommand replayed = CommandPayload.sign(f.organizer.getPrivate(), "status", Map.of(), used);
        assertFalse(f.engine.run(replayed).ok());
        assertTrue(f.command("status", Map.of()).ok());
    }

    @Test
    void theServerKnowsJudgesByTheOrganizersIdsOnly() {
        f.organizer().event(EngineFixture.peerGrid());
        f.judge("judge-1");
        Journal.Entry enrolled = f.journal.entries().stream().filter(e -> e.type().equals("judge-enrolled")).findFirst().orElseThrow();
        assertEquals(Set.of("judgeId", "publicKey", "codeHash"), enrolled.payload().keySet());
    }

    // ------------------------------------------------------------------ control characters in what the organizer types

    @Test
    void aTitleOrTeamNameWithAControlCharacterIsRefused() {
        f.organizer();
        assertEquals("title must be a line of 1 to 120 characters", f.command("create-event", Map.of("eventId", "e1",
                "title", "Peer review\u0007", "teams", EngineFixture.teams(), "grid", EngineFixture.peerGrid())).message());
        assertEquals("team name must be a line of 1 to 80 characters", f.command("create-event", Map.of("eventId", "e1",
                "title", "Peer review", "teams", List.of(Map.of("id", "team-a", "name", "Team\nA")),
                "grid", EngineFixture.peerGrid())).message());
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    @Test
    void theOrganizerCodeIsRateLimitedAndNeedsAValidKey() {
        String key = EngineFixture.pub(f.organizer);
        assertEquals("invalid public key", f.engine.enrollOrganizer(EngineFixture.ORGANIZER_CODE, "not-a-key", "host-a").reason());
        for (int i = 0; i < Enrollment.MAX_FAILED_PER_MINUTE; i++) {
            assertEquals("unknown or used code", f.engine.enrollOrganizer("WRONG-" + i, key, "host-a").reason());
        }
        assertEquals("too many failed attempts; wait a minute",
                f.engine.enrollOrganizer(EngineFixture.ORGANIZER_CODE, key, "host-a").reason());
        assertTrue(f.engine.enrollOrganizer(EngineFixture.ORGANIZER_CODE, key, "host-b").accepted());
    }

    @Test
    void anOnTimeChangeSurvivesARestart() throws Exception {
        f.organizer().event(EngineFixture.peerGrid());
        f.openRound("R1", 600);
        assertTrue(f.command("set-on-time", Map.of("teamId", "team-c", "onTime", true)).ok());
        f.restart();
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertEquals(10, EngineFixture.row(f.lastRanking(), "team-c").averageTenths());
    }

    @Test
    void theLastCommandSentAgainAfterARestartIsNamedAsAlreadyApplied() throws Exception {
        f.organizer().event(EngineFixture.peerGrid());
        SignedCommand open = CommandPayload.sign(f.organizer.getPrivate(), "open-round",
                Map.of("roundId", "R1", "durationSeconds", 600), ++f.seq);
        assertTrue(f.engine.run(open).ok());
        f.restart();
        assertEquals("command already applied before the restart", f.engine.run(open).message());
        SignedCommand older = CommandPayload.sign(f.organizer.getPrivate(), "status", Map.of(), f.seq - 1);
        assertEquals("command number already used", f.engine.run(older).message());
    }

    @Test
    void argumentsMayBe200000CharactersAndNotOneMore() {
        f.organizer();
        String pad = "x".repeat(200_000 - "{\"pad\":\"\"}".length());
        assertTrue(f.engine.run(CommandPayloadForTests.signRaw(f.organizer, "status", "{\"pad\":\"" + pad + "\"}", ++f.seq)).ok());
        assertEquals("malformed command",
                f.engine.run(CommandPayloadForTests.signRaw(f.organizer, "status", "{\"pad\":\"" + pad + "x\"}", ++f.seq)).message());
    }

    @Test
    void anEventHoldsAtMost200Teams() {
        f.organizer();
        List<Map<String, Object>> teams = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            teams.add(Map.of("id", "t-" + i, "name", "Team " + i));
        }
        assertEquals("teams must be a list of 1 to 200 teams", f.command("create-event",
                Map.of("eventId", "e1", "title", "T", "teams", teams, "grid", EngineFixture.peerGrid())).message());
        assertTrue(f.command("create-event", Map.of("eventId", "e1", "title", "T", "teams", teams.subList(0, 200),
                "grid", EngineFixture.peerGrid())).ok());
    }

    @Test
    void oneCommandIssuesAtMost200Codes() {
        f.organizer().event(EngineFixture.peerGrid());
        List<Map<String, Object>> judges = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            judges.add(Map.of("judgeId", "j-" + i));
        }
        assertEquals("judges must be a list of 1 to 200 judges", f.command("issue-codes", Map.of("judges", judges)).message());
        assertEquals("200 codes issued, valid 24 h; they are shown only now",
                f.command("issue-codes", Map.of("judges", judges.subList(0, 200))).message());
    }

    @Test
    void textAndNumberLimitsAreExact() {
        f.organizer();
        assertEquals("title must be a line of 1 to 120 characters", f.command("create-event", Map.of("eventId", "e1",
                "title", "t".repeat(121), "teams", EngineFixture.teams(), "grid", EngineFixture.peerGrid())).message());
        assertTrue(f.command("create-event", Map.of("eventId", "e1", "title", "t".repeat(120), "teams", EngineFixture.teams(),
                "grid", EngineFixture.peerGrid())).ok());
        String range = "duration in seconds must be a whole number from 10 to 2592000";
        assertEquals(range, f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 9)).message());
        assertEquals(range, f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 2_592_001)).message());
        assertTrue(f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 10)).ok());
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertTrue(f.command("open-round", Map.of("roundId", "R2", "durationSeconds", 2_592_000)).ok());
    }

    @Test
    void statusListsTheTeamsByNameForTheConsole() {
        f.organizer().event(EngineFixture.peerGrid());
        Map<String, String> status = f.command("status", Map.of()).data();
        assertEquals("Team A", status.get("team:team-a"));
        assertEquals("Team C", status.get("team:team-c"));
        assertEquals("3", status.get("teams"));
    }

    @Test
    void statusBeforeAnyEventIsEmptyButValid() {
        f.organizer();
        Map<String, String> status = f.command("status", Map.of()).data();
        assertEquals("", status.get("event"));
        assertEquals("", status.get("grid"));
        assertEquals("0", status.get("teams"));
        assertEquals("", status.get("round"));
        assertEquals("false", status.get("roundOpen"));
        assertEquals("0", status.get("secondsLeft"));
        assertFalse(status.containsKey("missing"));
    }

    @Test
    void statusCountsOnlyTheCurrentRoundAndLeavesOutOwnTeams() {
        f.organizer().event(EngineFixture.peerGrid());
        KeyPair judge1 = f.judge("judge-1");
        f.enroll("peer-1", f.issueWithOwnTeam("peer-1", "team-a"));
        f.openRound("R1", 600);
        f.engine.submit(f.evaluation(judge1, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        f.openRound("R2", 600);
        f.clock.advanceSeconds(100);
        Map<String, String> status = f.command("status", Map.of()).data();
        assertEquals("test-peer", status.get("grid"));
        assertEquals("3", status.get("teams"));
        assertEquals("2", status.get("codesIssued"));
        assertEquals("0", status.get("evaluations")); // the evaluation of R1 does not count in R2
        assertEquals("5", status.get("missing")); // judge-1 owes 3 teams, peer-1 owes 2 (not their own)
        assertEquals("500", status.get("secondsLeft"));
    }

    @Test
    void beforeAnyEventJudgesSeeNoRoundAndNoGrid() {
        RoundView view = f.engine.roundView();
        assertEquals("", view.roundId());
        assertFalse(view.open());
        assertNull(view.grid());
        assertTrue(view.teams().isEmpty());
    }

    @Test
    void openingClosingAndLatenessRepublishTheRanking() {
        f.organizer().event(EngineFixture.peerGrid());
        f.openRound("R1", 600);
        RankingEvent opened = f.lastRanking();
        assertEquals("R1", opened.roundId());
        assertEquals(10, EngineFixture.row(opened, "team-a").averageTenths()); // only the deadline point so far
        assertEquals(0, EngineFixture.row(opened, "team-c").averageTenths()); // late: no deadline point
        assertEquals("team-c is on time", f.command("set-on-time", Map.of("teamId", "team-c", "onTime", true)).message());
        assertEquals(10, EngineFixture.row(f.lastRanking(), "team-c").averageTenths());
        int published = f.published.size();
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertEquals(published + 1, f.published.size());
        assertEquals(f.journal.entries().get(f.journal.size() - 1).position() + 1, f.lastRanking().seq());
    }

    @Test
    void lateTeamsAreNamedByAKnownIdAndAYesOrNo() {
        f.organizer().event(EngineFixture.peerGrid());
        f.openRound("R1", 600);
        String wanted = "give a known team id and onTime true or false";
        assertEquals(wanted, f.command("set-on-time", Map.of("teamId", "team-z", "onTime", true)).message());
        assertEquals(wanted, f.command("set-on-time", Map.of("teamId", "team-a", "onTime", "yes")).message());
        assertEquals("team-a is late", f.command("set-on-time", Map.of("teamId", "team-a", "onTime", false)).message());
        assertEquals(0, EngineFixture.row(f.lastRanking(), "team-a").averageTenths());
    }
}
