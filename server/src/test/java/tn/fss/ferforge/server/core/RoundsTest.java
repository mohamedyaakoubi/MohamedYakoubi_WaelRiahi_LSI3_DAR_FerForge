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
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.score.ScorePayload;

/** F1, ADR 0006 and threat model T8, T10, T30: rounds opened, extended and closed by the organizer, across restarts. */
class RoundsTest {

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

    private Journal.Entry last() {
        return f.journal.entries().get(f.journal.size() - 1);
    }

    @Test
    void beforeAnyRoundJudgesSeeTheGridButNoRound() {
        RoundView view = f.engine.roundView();
        assertFalse(view.open());
        assertEquals("", view.roundId());
        assertEquals("test-peer", view.grid().id());
        assertEquals(3, view.teams().size());
    }

    @Test
    void aRoundOpensForItsDurationAndCanBeExtendedOrClosed() {
        f.openRound("R1", 600);
        assertEquals(600_000, f.engine.roundView().remainingMillis());
        assertTrue(f.command("extend-round", Map.of("roundId", "R1", "extraSeconds", 60, "reason", "network cut in room 2")).ok());
        assertEquals(660_000, f.engine.roundView().remainingMillis());
        assertEquals("network cut in room 2", last().payload().get("reason"));
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertFalse(f.engine.roundView().open());
    }

    @Test
    void anExtensionNeedsAReason() {
        f.openRound("R1", 600);
        assertEquals("reason must be a line of 1 to 200 characters",
                f.command("extend-round", Map.of("roundId", "R1", "extraSeconds", 60, "reason", " ")).message());
    }

    @Test
    void oneRoundAtATimeAndEachIdOnce() {
        f.openRound("R1", 600);
        assertEquals("round R1 is still open", f.command("open-round", Map.of("roundId", "R2", "durationSeconds", 600)).message());
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertTrue(f.command("open-round", Map.of("roundId", "R2", "durationSeconds", 600)).ok());
        assertTrue(f.command("close-round", Map.of("roundId", "R2")).ok());
        assertEquals("round id R1 was already used in this record; use R3", f.command("open-round", Map.of("roundId", "R1", "durationSeconds", 600)).message());
    }

    @Test
    void aRestartKeepsTheRoundItsTimeLeftAndItsNonce() throws Exception {
        f.openRound("R1", 600);
        String nonce = f.engine.roundView().nonce();
        f.clock.advanceSeconds(100);
        f.restart();
        RoundView view = f.engine.roundView();
        assertTrue(view.open());
        assertEquals(500_000, view.remainingMillis());
        assertEquals(nonce, view.nonce());
        assertEquals("round-resumed", last().type());
        assertEquals(500_000L, ((Number) last().payload().get("remainingMillis")).longValue());
    }

    @Test
    void aClockSetBackDuringARestartGivesNoExtraTime() throws Exception {
        f.openRound("R1", 600);
        KeyPair judge = f.judge("judge-1");
        f.clock.advanceSeconds(300);
        f.engine.submit(f.evaluation(judge, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        f.clock.changeSystemDateByHours(-1); // someone sets the server's date back while it is down
        f.restart();
        assertTrue(f.engine.roundView().remainingMillis() <= 300_000, "never more time than the record allows");
    }

    @Test
    void anExtensionSurvivesARestart() throws Exception {
        f.openRound("R1", 600);
        f.command("extend-round", Map.of("roundId", "R1", "extraSeconds", 120, "reason", "late start"));
        f.clock.advanceSeconds(100);
        f.restart();
        assertEquals(620_000, f.engine.roundView().remainingMillis());
    }

    @Test
    void aRoundThatRanOutWhileTheServerWasDownIsClosed() throws Exception {
        f.openRound("R1", 600);
        f.clock.advanceSeconds(700);
        f.restart();
        assertFalse(f.engine.roundView().open());
        assertEquals(0, f.engine.roundView().remainingMillis());
    }

    @Test
    void aClosedRoundStaysClosedAfterARestart() throws Exception {
        f.openRound("R1", 600);
        f.command("close-round", Map.of("roundId", "R1"));
        f.restart();
        assertFalse(f.engine.roundView().open());
        assertEquals("R1", f.engine.roundView().roundId());
        assertTrue(f.command("open-round", Map.of("roundId", "R2", "durationSeconds", 60)).ok());
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    @Test
    void onlyTheOpenRoundCanBeExtendedOrClosed() {
        assertEquals("round R1 is not open", f.command("close-round", Map.of("roundId", "R1")).message());
        f.openRound("R1", 600);
        assertEquals("round R9 is not open",
                f.command("extend-round", Map.of("roundId", "R9", "extraSeconds", 60, "reason", "wrong id")).message());
        assertEquals("round R9 is not open", f.command("close-round", Map.of("roundId", "R9")).message());
        assertTrue(f.engine.roundView().open());
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        assertEquals("round R1 is not open", f.command("close-round", Map.of("roundId", "R1")).message());
        assertEquals("round R1 is not open",
                f.command("extend-round", Map.of("roundId", "R1", "extraSeconds", 60, "reason", "too late")).message());
    }

    @Test
    void noEvaluationIsTakenBeforeTheFirstRound() {
        KeyPair judge = f.judge("judge-1");
        SignedScore early = ScorePayload.sign(judge.getPrivate(), "s-1", "R1", "team-a", "judge-1",
                EngineFixture.middleMarks(), EngineFixture.goodWords(), "no-nonce-yet");
        assertEquals("no round open", f.engine.submit(early).reason());
    }

    // ------------------------------------------------------------------ marking a team on time before the first round

    @Test
    void aLateTeamCanBeMarkedOnTimeBeforeTheFirstRound() {
        assertTrue(f.command("set-on-time", Map.of("teamId", "team-c", "onTime", true)).ok());
        assertTrue(f.published.isEmpty(), "no round yet, so no ranking to show");
        f.openRound("R1", 600);
        assertEquals(10, EngineFixture.row(f.lastRanking(), "team-c").averageTenths());
    }
}
