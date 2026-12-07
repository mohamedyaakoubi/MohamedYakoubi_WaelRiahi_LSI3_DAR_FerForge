package tn.fss.ferforge.server.rmi;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.rmi.server.RemoteObject;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyPair;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Codes;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;

/** The remote objects hand each call to the engine unchanged (F1, F2, F4, F5). */
class ScoreServiceImplTest {

    @TempDir
    Path dir;

    private static final String CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23";

    @Test
    void eachRemoteCallReachesTheEngine() throws Exception {
        KeyPair serverKeys = Ed25519Keys.generate();
        KeyPair organizer = Ed25519Keys.generate();
        try (Journal journal = Journal.open(dir.resolve("j.jsonl"));
             FeedbackStore feedback = FeedbackStore.open(dir.resolve("f.jsonl"))) {
            Engine engine = new Engine(journal, feedback, Clock.SYSTEM, serverKeys, Codes.hash(CODE), event -> { });
            OrganizerServiceImpl organizerService = new OrganizerServiceImpl(0, engine, tn.fss.ferforge.server.fairness.FairnessService.off());
            ScoreServiceImpl scoreService = new ScoreServiceImpl(0, engine);
            try {
                assertTrue(organizerService.enrollOrganizer(CODE, Ed25519Keys.encodePublic(organizer.getPublic())).accepted());
                Map<String, Object> grid = Map.of("id", "g", "title", "Grid", "mode", "jury",
                        "criteria", List.of(Map.of("id", "overall", "label", "Overall", "labelFr", "Global", "maxTenths", 100, "stepTenths", 5)));
                assertTrue(organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), "create-event", Map.of("eventId", "e1",
                        "title", "Event", "teams", List.of(Map.of("id", "team-a", "name", "Team A")), "grid", grid), 1)).ok());
                CommandResult codes = organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), "issue-codes",
                        Map.of("judges", List.of(Map.of("judgeId", "judge-1"))), 2));
                assertTrue(organizerService.run("main", CommandPayload.sign(organizer.getPrivate(), "open-round",
                        Map.of("roundId", "R1", "durationSeconds", 600), 3)).ok());

                RoundView view = scoreService.currentRound("main");
                assertEquals("R1", view.roundId());
                assertTrue(view.open());
                assertEquals("g", view.grid().id());
                assertEquals(Ed25519Keys.encodePublic(serverKeys.getPublic()), view.serverPublicKey());

                KeyPair judge = Ed25519Keys.generate();
                assertTrue(scoreService.enroll(codes.data().get("judge-1"), Ed25519Keys.encodePublic(judge.getPublic())).accepted());
                Receipt receipt = scoreService.submit("main", ScorePayload.sign(judge.getPrivate(), "s-1", "R1", "team-a", "judge-1",
                        Map.of("overall", 75), Feedback.none(), view.nonce()));
                assertTrue(receipt.accepted(), receipt.reason());
            } finally {
                UnicastRemoteObject.unexportObject(scoreService, true);
                UnicastRemoteObject.unexportObject(organizerService, true);
            }
        }
    }

    // ------------------------------------------------------------------ cases mutation testing found untested

    @Test
    void failedEnrollmentsThroughRmiCountAgainstTheCallersAddress() throws Exception {
        KeyPair organizer = Ed25519Keys.generate();
        try (Journal journal = Journal.open(dir.resolve("j2.jsonl"));
             FeedbackStore feedback = FeedbackStore.open(dir.resolve("f2.jsonl"))) {
            Engine engine = new Engine(journal, feedback, Clock.SYSTEM, Ed25519Keys.generate(), Codes.hash(CODE), event -> { });
            assertTrue(engine.enrollOrganizer(CODE, Ed25519Keys.encodePublic(organizer.getPublic()), "local").accepted());
            Map<String, Object> grid = Map.of("id", "g", "title", "Grid", "mode", "jury",
                    "criteria", List.of(Map.of("id", "overall", "label", "Overall", "labelFr", "Global", "maxTenths", 100, "stepTenths", 5)));
            assertTrue(engine.run(CommandPayload.sign(organizer.getPrivate(), "create-event", Map.of("eventId", "e1",
                    "title", "Event", "teams", List.of(Map.of("id", "team-a", "name", "Team A")), "grid", grid), 1)).ok());
            String code = engine.run(CommandPayload.sign(organizer.getPrivate(), "issue-codes",
                    Map.of("judges", List.of(Map.of("judgeId", "judge-1"))), 2)).data().get("judge-1");
            String key = Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic());
            ScoreServiceImpl service = new ScoreServiceImpl(0, engine);
            try {
                ScoreService stub = (ScoreService) RemoteObject.toStub(service);
                for (int i = 0; i < 10; i++) {
                    assertEquals("unknown or used code", stub.enroll("WRONG-" + i, key).reason());
                }
                assertEquals("too many failed attempts; wait a minute", stub.enroll(code, key).reason());
                // the failures were counted against the caller's real address, not an empty one
                assertEquals("unknown or used code", engine.enrollJudge("WRONG-X", key, "").reason());
                assertEquals("local", ScoreServiceImpl.clientHost()); // a call made in this process, not through RMI
                assertTrue(service.enroll(code, key).accepted()); // so it counts against another address
            } finally {
                UnicastRemoteObject.unexportObject(service, true);
            }
        }
    }
}
