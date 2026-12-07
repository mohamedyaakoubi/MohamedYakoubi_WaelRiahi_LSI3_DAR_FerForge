package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CheckAnswer;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Criterion;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.score.CheckPayload;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Codes;

/**
 * The walking skeleton in one JVM (design 8.1), with the organizer's part since slice S2: JNDI
 * lookups of both services, the organizer's enrollment and signed commands (event with the course's
 * peer-review grid, codes, a round), a judge's enrollment and signed evaluation through RMI, the
 * record, and the JMS ranking event, all under the real deserialization filter.
 */
class WalkingSkeletonTest {

    @TempDir
    Path dir;

    private static final String ORGANIZER_CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23";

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
    void anOrganizerOpensARoundAndAPeerReviewReachesTheRanking() throws Exception {
        int registryPort = freePort();
        var config = new ServerConfig(dir, registryPort, 0, "tcp://127.0.0.1:0", "127.0.0.1:0", Codes.hash(ORGANIZER_CODE),
                java.util.Optional.empty(), java.util.Optional.empty(), java.util.Optional.empty(), java.util.Optional.empty());
        try (FerForgeServer server = FerForgeServer.start(config, Clock.SYSTEM)) {
            BlockingQueue<RankingEvent> events = new LinkedBlockingQueue<>();
            try (var subscriber = new EventSubscriber(server.brokerUrl(), Topics.RANKING,
                    json -> events.add(RankingEvent.fromJson(json)))) {
                var context = FerForgeServer.jndi(registryPort);
                OrganizerService organizerService = (OrganizerService) context.lookup(OrganizerService.JNDI_NAME);
                ScoreService scoreService = (ScoreService) context.lookup(ScoreService.JNDI_NAME);
                AiService aiService = (AiService) context.lookup(AiService.JNDI_NAME);
                context.close();

                KeyPair organizer = Ed25519Keys.generate();
                assertTrue(organizerService.enrollOrganizer(ORGANIZER_CODE, Ed25519Keys.encodePublic(organizer.getPublic())).accepted());
                Map<String, Object> grid = CanonicalJson.read(Files.readString(Path.of("..", "grids", "peer-review-dar-2026.json"),
                        StandardCharsets.UTF_8));
                CommandResult created = organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), "create-event",
                        Map.of("eventId", "dar-2026", "title", "DAR peer review", "grid", grid, "teams",
                                List.of(Map.of("id", "team-a", "name", "Team A"), Map.of("id", "team-b", "name", "Team B"))), 1));
                assertTrue(created.ok(), created.message());
                CommandResult codes = organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), "issue-codes",
                        Map.of("judges", List.of(Map.of("judgeId", "rev-1", "ownTeam", "team-b"))), 2));
                assertTrue(organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), "open-round",
                        Map.of("roundId", "R1", "durationSeconds", 600), 3)).ok());

                KeyPair reviewer = Ed25519Keys.generate();
                assertTrue(scoreService.enroll(codes.data().get("rev-1"), Ed25519Keys.encodePublic(reviewer.getPublic())).accepted());
                RoundView round = scoreService.currentRound("main");
                assertTrue(round.open());
                assertEquals("dar-2026-peer-review", round.grid().id());
                assertEquals(CheckAnswer.off("the AI helper is not set up on this server"),
                        aiService.checkComment("main", CheckPayload.sign(reviewer.getPrivate(), "rev-1", "a",
                                round.grid().criteria().get(0).id(), 0, "Weak.", round.nonce())), "the AI is optional: all below works without it");

                Map<String, Integer> marks = new HashMap<>();
                int total = 0;
                for (Criterion c : round.grid().criteria()) {
                    int mark = c.maxTenths() - c.stepTenths(); // not 0, not full, not below half: no comment needed
                    marks.put(c.id(), mark);
                    total += mark;
                }
                Feedback words = new Feedback(Map.of(), "The live ranking reached every screen at once.",
                        "The video could explain the audit tool more slowly.", Map.of());
                var evaluation = ScorePayload.sign(reviewer.getPrivate(), UUID.randomUUID().toString(), round.roundId(),
                        "team-a", "rev-1", marks, words, round.nonce());
                Receipt receipt = scoreService.submit("main", evaluation);
                assertTrue(receipt.accepted(), receipt.reason());
                assertTrue(Ed25519Keys.verify(round.serverPublicKey(),
                        Receipt.signedBytes(evaluation.scoreId(), receipt.position(), receipt.recordHash()), receipt.serverSignature()));

                RankingEvent event = null;
                for (int i = 0; i < 3 && (event == null || event.rows().stream().allMatch(r -> r.count() == 0)); i++) {
                    event = events.poll(5, TimeUnit.SECONDS);
                }
                assertTrue(event != null, "the ranking event should arrive");
                RankingEvent.Row teamA = event.rows().stream().filter(r -> r.teamId().equals("team-a")).findFirst().orElseThrow();
                assertEquals("Team A", teamA.name());
                assertEquals(1, teamA.count());
                assertEquals(total + 10, teamA.averageTenths()); // the deadline point: team-a is on time
                assertEquals(300, event.maxTenths());
            }
        }
    }
}
