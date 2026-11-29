package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.security.KeyPair;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.messaging.RankingEvent;

/** F6, ADR 0013 and the S3 failure rows: at start the server publishes the current ranking once. */
class RepublishTest {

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
    void afterARestartTheCurrentRankingIsPublishedNumberedAfterTheRecord() throws Exception {
        KeyPair judge = f.judge("judge-1");
        f.openRound("R1", 600);
        f.engine.submit(f.evaluation(judge, "judge-1", "s-1", "team-a", EngineFixture.middleMarks(), EngineFixture.goodWords()));
        long lastSeqBefore = f.lastRanking().seq();
        f.restart();
        int before = f.published.size();
        f.engine.publishCurrentRanking();
        assertEquals(before + 1, f.published.size());
        RankingEvent event = f.lastRanking();
        assertEquals(f.journal.size(), event.seq(), "numbered after the last record entry");
        assertTrue(event.seq() > lastSeqBefore, "newer than anything a screen saw before the restart");
        assertEquals(1, EngineFixture.row(event, "team-a").count());
        assertEquals("R1", event.roundId());
    }

    @Test
    void beforeAnyRoundNothingIsPublished() {
        f.engine.publishCurrentRanking();
        assertTrue(f.published.isEmpty());
    }
}
