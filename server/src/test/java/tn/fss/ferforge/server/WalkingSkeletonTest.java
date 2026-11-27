package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.server.core.Clock;

/**
 * The walking skeleton in one JVM (design 8.1): JNDI lookup, enrollment, a signed score through RMI,
 * the record, and the JMS ranking event, with the real deserialization filter on the command line.
 */
class WalkingSkeletonTest {

    @TempDir
    Path dir;

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @Test
    void theJvmRunsWithTheProjectFilter() {
        assertEquals(SerialFilters.PATTERN, System.getProperty("jdk.serialFilter"),
                "surefire must start the JVM with -Djdk.serialFilter equal to SerialFilters.PATTERN");
    }

    @Test
    void aJudgeScoresATeamAndTheRankingArrives() throws Exception {
        int registryPort = freePort();
        var config = new ServerConfig(dir, registryPort, 0, "tcp://127.0.0.1:0", "R1", List.of("team-A", "team-B"), 600,
                Map.of("CODE-1", "judge-1"));
        try (FerForgeServer server = FerForgeServer.start(config, Clock.SYSTEM)) {
            BlockingQueue<RankingEvent> events = new LinkedBlockingQueue<>();
            try (var subscriber = new EventSubscriber(server.brokerUrl(), Topics.RANKING,
                    json -> events.add(RankingEvent.fromJson(json)))) {
                var context = FerForgeServer.jndi(registryPort);
                ScoreService service = (ScoreService) context.lookup(ScoreService.JNDI_NAME);
                context.close();

                var keys = Ed25519Keys.generate();
                assertTrue(service.enroll("CODE-1", Ed25519Keys.encodePublic(keys.getPublic()), "Judge One").accepted());
                RoundView round = service.currentRound();
                assertTrue(round.open());

                var score = ScorePayload.sign(keys.getPrivate(), UUID.randomUUID().toString(), round.roundId(), "team-A",
                        "judge-1", 75, round.nonce());
                Receipt receipt = service.submit(score);
                assertTrue(receipt.accepted(), receipt.reason());
                assertTrue(Ed25519Keys.verify(round.serverPublicKey(),
                        Receipt.signedBytes(score.scoreId(), receipt.position(), receipt.recordHash()),
                        receipt.serverSignature()));

                RankingEvent event = events.poll(5, TimeUnit.SECONDS);
                assertTrue(event != null, "the ranking event should arrive");
                assertEquals("team-A", event.rows().get(0).teamId());
                assertEquals(75, event.rows().get(0).averageTenths());
            }
        }
    }
}
