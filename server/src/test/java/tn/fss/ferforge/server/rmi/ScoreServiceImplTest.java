package tn.fss.ferforge.server.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Journal;
import tn.fss.ferforge.server.core.JudgeRegistry;
import tn.fss.ferforge.server.core.Round;
import tn.fss.ferforge.server.core.Scoring;

/** The remote object hands each call to the rules unchanged (F2, F4, F5). */
class ScoreServiceImplTest {

    @TempDir
    Path dir;

    @Test
    void eachRemoteCallReachesTheRules() throws Exception {
        Round round = Round.open("R1", List.of("team-A"), 600, Clock.SYSTEM);
        JudgeRegistry judges = new JudgeRegistry(Map.of("CODE-1", "judge-1"));
        KeyPair serverKeys = Ed25519Keys.generate();
        String serverPublic = Ed25519Keys.encodePublic(serverKeys.getPublic());
        try (Journal journal = Journal.open(dir.resolve("j.jsonl"))) {
            Scoring scoring = new Scoring(round, judges, journal, Clock.SYSTEM, serverKeys.getPrivate(), event -> { });
            ScoreServiceImpl service = new ScoreServiceImpl(0, round, judges, scoring, Clock.SYSTEM, serverPublic);
            try {
                RoundView view = service.currentRound();
                assertEquals("R1", view.roundId());
                assertEquals(List.of("team-A"), view.teams());
                assertTrue(view.open());
                assertTrue(view.remainingMillis() > 0);
                assertEquals(round.nonce(), view.nonce());
                assertEquals(serverPublic, view.serverPublicKey());

                KeyPair judge = Ed25519Keys.generate();
                assertTrue(service.enroll("CODE-1", Ed25519Keys.encodePublic(judge.getPublic()), "Judge One").accepted());
                Receipt receipt = service.submit(
                        ScorePayload.sign(judge.getPrivate(), "s-1", "R1", "team-A", "judge-1", 75, round.nonce()));
                assertTrue(receipt.accepted(), receipt.reason());
                assertEquals(1, journal.size());
            } finally {
                UnicastRemoteObject.unexportObject(service, true);
            }
        }
    }
}
