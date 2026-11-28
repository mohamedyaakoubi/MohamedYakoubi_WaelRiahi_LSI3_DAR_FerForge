package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.messaging.RankingEvent;

/** Failure rows and threat model T6, T27: a broker failure, a restart, and a changed comment. */
class ScoringRestartTest {

    @TempDir
    Path dir;

    private EngineFixture f;
    private KeyPair judge1;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
        judge1 = f.judge("judge-1");
        f.openRound("R1", 600);
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    private SignedScore eval(String scoreId, String team) {
        return f.evaluation(judge1, "judge-1", scoreId, team, EngineFixture.middleMarks(), EngineFixture.goodWords());
    }

    @Test
    void aBrokerFailureDoesNotLoseTheEvaluation() throws Exception {
        f.publisher = event -> {
            throw new IllegalStateException("broker down");
        };
        f.restart();
        assertTrue(f.engine.submit(eval("s-1", "team-a")).accepted());
        assertEquals("score", f.journal.entries().get(f.journal.size() - 1).type());
    }

    @Test
    void aRestartKeepsTheRankingTheReceiptsAndTheEventNumbers() throws Exception {
        SignedScore first = eval("s-1", "team-a");
        Receipt original = f.engine.submit(first);
        f.engine.submit(eval("s-2", "team-b"));
        f.restart();
        Receipt again = f.engine.submit(first);
        assertTrue(again.accepted());
        assertEquals(original.position(), again.position());
        assertEquals(original.recordHash(), again.recordHash());
        assertArrayEquals(original.serverSignature(), again.serverSignature());
        KeyPair judge2 = f.judge("judge-2");
        f.engine.submit(f.evaluation(judge2, "judge-2", "s-3", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        RankingEvent ranking = f.lastRanking();
        assertEquals(2, EngineFixture.row(ranking, "team-a").count());
        assertEquals(1, EngineFixture.row(ranking, "team-b").count());
        assertEquals(f.journal.entries().get(f.journal.size() - 1).position() + 1, ranking.seq());
    }

    @Test
    void aChangedCommentStopsTheStart() throws Exception {
        f.engine.submit(eval("s-1", "team-a"));
        f.close(); // closing twice later is harmless: a closed file channel ignores close()
        Path feedbackFile = dir.resolve("feedback.jsonl");
        Files.writeString(feedbackFile, Files.readString(feedbackFile, StandardCharsets.UTF_8)
                .replace("works on every screen", "works on no screen"), StandardCharsets.UTF_8);
        assertEquals("the words of score s-1 do not match their fingerprint",
                assertThrows(IllegalStateException.class, f::start).getMessage());
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    @Test
    void missingWordsStopTheStart() throws Exception {
        f.engine.submit(eval("s-1", "team-a"));
        f.close();
        Files.writeString(dir.resolve("feedback.jsonl"), "", StandardCharsets.UTF_8); // the record still points to them
        assertEquals("the words of score s-1 are missing", assertThrows(IllegalStateException.class, f::start).getMessage());
    }
}
