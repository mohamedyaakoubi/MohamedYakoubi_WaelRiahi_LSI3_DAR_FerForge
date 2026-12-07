package tn.fss.ferforge.server.fairness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.rmi.server.RemoteObject;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyPair;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.core.Clock;
import tn.fss.ferforge.server.core.Codes;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.FeedbackStore;
import tn.fss.ferforge.server.core.Journal;
import tn.fss.ferforge.server.rmi.OrganizerServiceImpl;

/**
 * The organizer's fairness command through real RMI (design F12): only a signed one reaches the
 * bridge, and judges go on scoring while it runs. The last test runs the whole chain, to the Java 8
 * bridge and the Python service, when FERFORGE_BRIDGE_TEST names a running bridge
 * ({@code corba-bridge/integration-test.sh} starts both).
 */
class FairnessChainTest {

    private static final String CODE = "TEST-ORGA-NIZE-RBOO-TSTR-AP42";

    @TempDir
    Path dir;

    private final KeyPair organizer = Ed25519Keys.generate();
    private final Map<String, KeyPair> judges = new HashMap<>();
    private Journal journal;
    private FeedbackStore feedback;
    private Engine engine;
    private OrganizerServiceImpl exported;
    private long seq;

    /** The worked case: judge a (harsh) sees t0 and t1, judge b (generous) sees t1 and t2. */
    @BeforeEach
    void setUp() throws Exception {
        journal = Journal.open(dir.resolve("journal.jsonl"));
        feedback = FeedbackStore.open(dir.resolve("feedback.jsonl"));
        engine = new Engine(journal, feedback, Clock.SYSTEM, Ed25519Keys.generate(), Codes.hash(CODE), event -> { });
        assertTrue(engine.enrollOrganizer(CODE, Ed25519Keys.encodePublic(organizer.getPublic()), "test").accepted());
        Map<String, Object> grid = Map.of("id", "g", "title", "Grid", "mode", "jury",
                "criteria", List.of(Map.of("id", "overall", "label", "Overall", "labelFr", "Global", "maxTenths", 100, "stepTenths", 5)));
        run("create-event", Map.of("eventId", "e1", "title", "Event", "grid", grid, "teams",
                List.of(Map.of("id", "t0", "name", "T0"), Map.of("id", "t1", "name", "T1"), Map.of("id", "t2", "name", "T2"))));
        Map<String, String> codes = run("issue-codes", Map.of("judges", List.of(Map.of("judgeId", "a"), Map.of("judgeId", "b")))).data();
        codes.forEach((id, code) -> {
            judges.put(id, Ed25519Keys.generate());
            assertTrue(engine.enrollJudge(code, Ed25519Keys.encodePublic(judges.get(id).getPublic()), "test").accepted());
        });
        run("open-round", Map.of("roundId", "R1", "durationSeconds", 600));
        score("a", "t0", 50);
        score("a", "t1", 30);
        score("b", "t1", 70);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (exported != null) {
            UnicastRemoteObject.unexportObject(exported, true);
        }
        journal.close();
        feedback.close();
    }

    private CommandResult run(String name, Map<String, Object> args) {
        CommandResult result = engine.run(CommandPayload.sign(organizer.getPrivate(), name, args, ++seq));
        assertTrue(result.ok(), result.message());
        return result;
    }

    private void score(String judge, String team, int tenths) {
        assertTrue(engine.submit(ScorePayload.sign(judges.get(judge).getPrivate(), judge + "-" + team, "R1", team, judge,
                Map.of("overall", tenths), Feedback.none(), engine.roundView().nonce())).accepted());
    }

    private OrganizerService export(InetSocketAddress bridge) throws Exception {
        exported = new OrganizerServiceImpl(0, engine, FairnessService.through(bridge, journal, engine));
        return (OrganizerService) RemoteObject.toStub(exported);
    }

    private CommandResult send(OrganizerService service, KeyPair key, String name, Map<String, Object> args) throws Exception {
        return service.run("main", CommandPayload.sign(key.getPrivate(), name, args, ++seq));
    }

    /** Sends the fairness command until the analysis is done, as the organizer's tool does. */
    private CommandResult analyse(OrganizerService service) throws Exception {
        CommandResult result = send(service, organizer, "fairness", Map.of("roundId", "R1"));
        for (int i = 0; i < 300 && result.ok() && "working".equals(result.data().get("state")); i++) {
            Thread.sleep(200);
            result = send(service, organizer, "fairness", Map.of("roundId", "R1"));
        }
        return result;
    }

    @Test
    void onlyTheOrganizerReachesTheBridgeAndJudgesNeverWaitForIt() throws Exception {
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        try (ServerSocket listener = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            Thread bridge = new Thread(() -> {
                while (true) {
                    try (Socket s = listener.accept()) {
                        new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
                        asked.countDown();
                        answer.await(10, TimeUnit.SECONDS); // only the first analysis is held
                        s.getOutputStream().write("{\"ok\":true,\"report\":{\"roundId\":\"R1\",\"connected\":true,\"flags\":[]}}\n"
                                .getBytes(StandardCharsets.UTF_8));
                    } catch (Exception e) {
                        return; // the test is over
                    }
                }
            });
            bridge.setDaemon(true);
            bridge.start();
            OrganizerService service = export(InetSocketAddress.createUnresolved("127.0.0.1", listener.getLocalPort()));

            assertEquals("bad signature", send(service, Ed25519Keys.generate(), "fairness", Map.of("roundId", "R1")).message());
            assertFalse(asked.await(200, TimeUnit.MILLISECONDS), "an unsigned command costs no analysis (T55)");

            CommandResult first = CompletableFuture.supplyAsync(() -> {
                try {
                    return send(service, organizer, "fairness", Map.of("roundId", "R1"));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            }).get(3, TimeUnit.SECONDS);
            assertEquals("working", first.data().get("state"), "the remote call answers at once: the organizer's tool waits 15 s at most");
            assertTrue(asked.await(5, TimeUnit.SECONDS));
            CompletableFuture.runAsync(() -> score("b", "t2", 60)).get(3, TimeUnit.SECONDS); // the analysis still runs
            assertEquals("working", send(service, organizer, "fairness", Map.of("roundId", "R1")).data().get("state"));
            answer.countDown();
            CommandResult result = analyse(service); // the score came in meanwhile: a new analysis on the grown record
            assertTrue(result.ok(), result.message());
            assertEquals(String.valueOf(journal.size()), result.data().get("basedOnRecords"));
            score("a", "t2", 50); // a score after the report: the report no longer describes the round

            assertTrue(send(service, organizer, "close-round", Map.of("roundId", "R1")).ok());
            assertEquals("the scores changed after that analysis; run it again", send(service, organizer, "choose-ranking",
                    Map.of("roundId", "R1", "ranking", "raw", "reportHash", result.data().get("reportHash"), "reason", "x")).message());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void theWholeChainToPythonAndBackEndsInARecordedChoice() throws Exception {
        String bridge = System.getenv("FERFORGE_BRIDGE_TEST");
        assumeTrue(bridge != null && !bridge.isEmpty(), "no bridge named");
        OrganizerService service = export(InetSocketAddress.createUnresolved(bridge.split(":")[0], Integer.parseInt(bridge.split(":")[1])));
        score("b", "t2", 60);
        assertTrue(send(service, organizer, "close-round", Map.of("roundId", "R1")).ok());

        CommandResult result = analyse(service);
        assertTrue(result.ok(), result.message());
        Map<String, Object> report = CanonicalJson.read(result.data().get("report"));
        List<Map<String, Object>> teams = (List<Map<String, Object>>) report.get("teams");
        assertEquals(List.of(70.0, 50.0, 40.0), teams.stream().map(t -> t.get("adjusted")).toList(), "worked by hand");
        assertEquals(List.of(2, 3, 1), teams.stream().map(t -> t.get("rawRank")).toList());
        assertEquals(2, report.get("missingCount"), "a owes t2, b owes t0");
        assertTrue(result.data().values().stream().anyMatch(v -> v.startsWith("rankings-differ (t0)")), result.data().toString());

        CommandResult again = analyse(service);
        assertEquals(result.data().get("reportHash"), again.data().get("reportHash"), "the same record gives the same report (T57)");
        CommandResult chosen = send(service, organizer, "choose-ranking", Map.of("roundId", "R1", "ranking", "adjusted",
                "reportHash", again.data().get("reportHash"), "reason", "a is much harsher than b"));
        assertTrue(chosen.ok(), chosen.message());
        assertEquals("ranking-chosen", journal.entries().get(journal.size() - 1).type());
    }
}
