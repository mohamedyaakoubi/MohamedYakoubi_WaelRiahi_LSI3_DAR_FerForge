package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.audit.Audit;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Codes;

/**
 * Spaces (tenants): the server owner gives another organizer a space of their own through a signed
 * command in the main record. That organizer enrolls a fresh console with a one-time code, runs
 * their own events, codes and judges, and nobody's key works in another's space. A restart keeps
 * every space, and each space's record passes the audit on its own.
 */
class SpacesTest {

    @TempDir
    Path dir;

    private static final String OWNER_CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23";

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private long ownerSeq;
    private long otherSeq;

    private ServerConfig config(int registryPort) {
        return new ServerConfig(dir, registryPort, 0, "tcp://127.0.0.1:0", "127.0.0.1:0", Codes.hash(OWNER_CODE),
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static Map<String, Object> grid() throws Exception {
        return CanonicalJson.read(Files.readString(Path.of("..", "grids", "hackathon-jury.json"), StandardCharsets.UTF_8));
    }

    @Test
    void anOrganizerRunsTheirOwnSpaceAndNoKeyCrossesSpaces() throws Exception {
        int registryPort = freePort();
        KeyPair owner = Ed25519Keys.generate();
        KeyPair other = Ed25519Keys.generate();
        String organizerCode;
        try (FerForgeServer server = FerForgeServer.start(config(registryPort), Clock.SYSTEM)) {
            var context = FerForgeServer.jndi(registryPort);
            OrganizerService organizers = (OrganizerService) context.lookup(OrganizerService.JNDI_NAME);
            ScoreService scores = (ScoreService) context.lookup(ScoreService.JNDI_NAME);
            context.close();

            EnrollResult ownerIn = organizers.enrollOrganizer(OWNER_CODE, Ed25519Keys.encodePublic(owner.getPublic()));
            assertTrue(ownerIn.accepted());
            assertEquals("main", ownerIn.spaceId());

            CommandResult created = organizers.run("main", CommandPayload.sign(owner.getPrivate(), "create-space",
                    Map.of("spaceId", "dar-class", "title", "DAR class of 2026"), ++ownerSeq));
            assertTrue(created.ok(), created.message());
            organizerCode = created.data().get("organizerCode");
            assertEquals("the space dar-class exists already", organizers.run("main", CommandPayload.sign(owner.getPrivate(),
                    "create-space", Map.of("spaceId", "dar-class", "title", "Again"), ++ownerSeq)).message());
            assertEquals("DAR class of 2026", organizers.run("main", CommandPayload.sign(owner.getPrivate(), "status", Map.of(),
                    ++ownerSeq)).data().get("space:dar-class"));

            EnrollResult otherIn = organizers.enrollOrganizer(organizerCode, Ed25519Keys.encodePublic(other.getPublic()));
            assertTrue(otherIn.accepted(), otherIn.reason());
            assertEquals("dar-class", otherIn.spaceId());

            // each key works in its own space only
            assertEquals("bad signature", organizers.run("dar-class", CommandPayload.sign(owner.getPrivate(), "status", Map.of(),
                    ++ownerSeq)).message());
            assertEquals("bad signature", organizers.run("main", CommandPayload.sign(other.getPrivate(), "status", Map.of(),
                    ++otherSeq)).message());
            assertEquals("only the server owner's space can create spaces", organizers.run("dar-class", CommandPayload.sign(
                    other.getPrivate(), "create-space", Map.of("spaceId", "x", "title", "X"), ++otherSeq)).message());
            assertEquals("unknown space", organizers.run("nowhere", CommandPayload.sign(other.getPrivate(), "status", Map.of(),
                    ++otherSeq)).message());

            assertTrue(organizers.run("dar-class", CommandPayload.sign(other.getPrivate(), "create-event", Map.of("eventId", "final",
                    "title", "Hackathon final", "grid", grid(), "teams", List.of(Map.of("id", "team-01", "name", "Team One"),
                            Map.of("id", "team-02", "name", "Team Two"))), ++otherSeq)).ok());
            CommandResult codes = organizers.run("dar-class", CommandPayload.sign(other.getPrivate(), "issue-codes",
                    Map.of("judges", List.of(Map.of("judgeId", "judge-1"))), ++otherSeq));
            assertTrue(codes.ok(), codes.message());
            assertTrue(organizers.run("dar-class", CommandPayload.sign(other.getPrivate(), "open-round",
                    Map.of("roundId", "R1", "durationSeconds", 600), ++otherSeq)).ok());
            assertEquals("", scores.currentRound("main").roundId(), "the main space has no event: nothing leaked into it");

            BlockingQueue<RankingEvent> events = new LinkedBlockingQueue<>();
            try (var subscriber = new EventSubscriber(server.brokerUrl(), Topics.ranking("dar-class"),
                    json -> events.add(RankingEvent.fromJson(json)))) {
                KeyPair judge = Ed25519Keys.generate();
                EnrollResult judgeIn = scores.enroll(codes.data().get("judge-1"), Ed25519Keys.encodePublic(judge.getPublic()));
                assertTrue(judgeIn.accepted(), judgeIn.reason());
                assertEquals("dar-class", judgeIn.spaceId(), "the code found its space");
                // T117: who is here goes to the space's own organizer, through a signed command, and nowhere else
                String seen = "";
                for (int i = 0; i < 30 && !seen.contains("judge-1"); i++) {
                    Thread.sleep(200);
                    seen = organizers.run("dar-class", CommandPayload.sign(other.getPrivate(), "presence", Map.of(), ++otherSeq))
                            .data().getOrDefault("presence", "");
                }
                assertTrue(seen.contains("\"judgeId\":\"judge-1\""), seen);
                String ownerSees = organizers.run("main", CommandPayload.sign(owner.getPrivate(), "presence", Map.of(), ++ownerSeq))
                        .data().get("presence");
                assertFalse(ownerSees.contains("judge-1"), "the owner's space never shows another space's judges");
                assertEquals("bad signature", organizers.run("dar-class", CommandPayload.sign(owner.getPrivate(), "presence",
                        Map.of(), ++ownerSeq)).message());
                RoundView round = scores.currentRound("dar-class");
                assertTrue(round.open());
                Map<String, Integer> marks = new java.util.HashMap<>();
                round.grid().criteria().forEach(c -> marks.put(c.id(), c.maxTenths() / 2 + c.stepTenths()));
                var evaluation = ScorePayload.sign(judge.getPrivate(), UUID.randomUUID().toString(), "R1", "team-01", "judge-1",
                        marks, new Feedback(Map.of(), "", "", Map.of()), round.nonce());
                assertFalse(scores.submit("main", evaluation).accepted(), "another space never takes it");
                var receipt = scores.submit("dar-class", evaluation);
                assertTrue(receipt.accepted(), receipt.reason());
                RankingEvent event = null;
                for (int i = 0; i < 5 && (event == null || event.rows().stream().allMatch(r -> r.count() == 0)); i++) {
                    event = events.poll(5, TimeUnit.SECONDS);
                }
                assertTrue(event != null && event.rows().stream().anyMatch(r -> r.count() == 1), "the space's own topic carries it");
            }
        }

        // a restart keeps the space, its organizer and its record; each record passes the audit on its own
        try (FerForgeServer server = FerForgeServer.start(config(registryPort), Clock.SYSTEM)) {
            assertEquals(2, server.spaces().size());
            var context = FerForgeServer.jndi(registryPort);
            OrganizerService organizers = (OrganizerService) context.lookup(OrganizerService.JNDI_NAME);
            context.close();
            assertEquals("Hackathon final", organizers.run("dar-class", CommandPayload.sign(other.getPrivate(), "status", Map.of(),
                    ++otherSeq)).data().get("event"));
            EnrollResult again = organizers.enrollOrganizer(organizerCode, Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()));
            assertFalse(again.accepted(), "the organizer code works once");
        }
        Path spaceRecord = dir.resolve("spaces").resolve("dar-class").resolve("journal.jsonl");
        Audit.Report mainAudit = Audit.check(Files.readAllLines(dir.resolve("journal.jsonl")), null);
        Audit.Report spaceAudit = Audit.check(Files.readAllLines(spaceRecord), null);
        assertTrue(mainAudit.ok(), mainAudit.problems().toString());
        assertTrue(spaceAudit.ok(), spaceAudit.problems().toString());
        assertEquals(1, spaceAudit.scores());
        assertTrue(Files.readString(dir.resolve("journal.jsonl")).contains("\"space-created\""), "the main record says who got a space");
        assertFalse(Files.readString(dir.resolve("journal.jsonl")).contains(organizerCode), "the code itself is never stored");
    }
}
