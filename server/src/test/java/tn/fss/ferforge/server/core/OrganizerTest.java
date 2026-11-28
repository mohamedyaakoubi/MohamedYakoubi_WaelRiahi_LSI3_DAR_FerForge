package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.score.CommandPayload;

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
        assertEquals("an event already exists", f.command("create-event", Map.of("eventId", "e2", "title", "Again",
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
        assertEquals("duration in seconds must be a whole number from 10 to 86400",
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
}
