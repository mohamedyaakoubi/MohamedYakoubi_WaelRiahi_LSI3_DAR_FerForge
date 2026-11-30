package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.security.KeyPair;
import java.util.Optional;
import java.util.Set;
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
    }
}
