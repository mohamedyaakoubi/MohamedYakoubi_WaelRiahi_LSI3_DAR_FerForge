package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.CommandResult;

/** F17: what each judge still owes in the current round, as the organizer's console shows it. */
class ProgressTest {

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

    @Test
    void beforeTheFirstRoundThereIsNoProgress() {
        CommandResult result = f.command("progress", Map.of());
        assertTrue(result.ok());
        assertEquals("no round yet", result.message());
        assertEquals(Map.of(), result.data());
    }

    @Test
    void eachJudgeShowsEvaluationsDoneOutOfThoseOwedInTheCurrentRound() {
        KeyPair judge1 = f.judge("judge-1");
        f.enroll("peer-1", f.issueWithOwnTeam("peer-1", "team-a"));
        f.openRound("R1", 600);
        f.engine.submit(f.evaluation(judge1, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        f.engine.submit(f.evaluation(judge1, "judge-1", "s-2", "team-b", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        CommandResult result = f.command("progress", Map.of());
        assertEquals("round R1", result.message());
        assertEquals(Map.of("judge-1", "2/3", "peer-1", "0/2"), result.data(), "a peer owes nothing to their own team");
        assertTrue(f.command("close-round", Map.of("roundId", "R1")).ok());
        f.openRound("R2", 600);
        assertEquals(Map.of("judge-1", "0/3", "peer-1", "0/2"), f.command("progress", Map.of()).data(), "a new round starts from zero");
    }
}
