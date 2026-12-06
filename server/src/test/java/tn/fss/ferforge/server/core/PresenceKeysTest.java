package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** F7 and threat model T38: presence checks heartbeats against the keys bound at enrollment, and nothing else. */
class PresenceKeysTest {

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
    void presenceKnowsEachEnrolledJudgeAndItsKey() {
        KeyPair judge1 = f.judge("judge-1");
        f.issue("judge-2"); // a code, but no key yet
        assertEquals(Set.of("judge-1"), f.engine.judgeIds());
        assertEquals(Optional.of(EngineFixture.pub(judge1)), f.engine.publicKeyOf("judge-1"));
        assertEquals(Optional.empty(), f.engine.publicKeyOf("judge-2"));
        assertEquals(Optional.empty(), f.engine.publicKeyOf("nobody"));
        assertEquals(Optional.empty(), f.engine.publicKeyOf(null));
    }

    /** Issue 23: a score whose disk write is slow holds the engine's lock; heartbeats must not queue behind it. */
    @Test
    void presenceNeverWaitsForTheScoringLock() throws Exception {
        KeyPair judge1 = f.judge("judge-1");
        synchronized (f.engine) { // what a slow score does
            assertEquals(Optional.of(EngineFixture.pub(judge1)),
                    CompletableFuture.supplyAsync(() -> f.engine.publicKeyOf("judge-1")).get(5, TimeUnit.SECONDS));
            assertEquals(Set.of("judge-1"),
                    CompletableFuture.supplyAsync(() -> f.engine.judgeIds()).get(5, TimeUnit.SECONDS));
        }
    }
}
