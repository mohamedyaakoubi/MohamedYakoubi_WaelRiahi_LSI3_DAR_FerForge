package tn.fss.ferforge.server.fairness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.server.core.Journal;

/** Design F12 and threat model T57: what the organizer gets back, and which report the server remembers. */
class FairnessServiceTest {

    private final List<String> noted = new ArrayList<>();
    private final List<Map<String, Object>> asked = new ArrayList<>();

    private static Journal.Entry entry(long position, String type, Map<String, Object> payload) {
        return new Journal.Entry(position, type, payload, 1_000L + position, "", "0123456789abcdef".repeat(4));
    }

    private static List<Journal.Entry> record() {
        Map<String, Object> grid = Map.of("id", "g", "title", "Grid", "mode", "jury",
                "criteria", List.of(Map.of("id", "idea", "label", "Idea", "labelFr", "Idée", "maxTenths", 100, "stepTenths", 5)),
                "rules", Map.of("commentWhenExtreme", false, "finalComment", false));
        return List.of(entry(0, "event-created", Map.of("teams", List.of(Map.of("id", "t1", "name", "T1", "onTime", true)), "grid", grid)),
                entry(1, "round-opened", Map.of("roundId", "R1", "teams", List.of("t1"))));
    }

    private static Map<String, Object> report() {
        return new HashMap<>(Map.of("roundId", "R1", "connected", true, "flags",
                List.of(Map.of("code", "low-agreement", "subject", "idea", "message", "judges agree little on idea"),
                        Map.of("code", "missing-evaluations", "subject", "", "message", "3 evaluations are missing"))));
    }

    private FairnessService service(FairnessService.Analysis analysis) {
        return new FairnessService(FairnessServiceTest::record, request -> {
            asked.add(request);
            return analysis.analyse(request);
        }, (round, hash, records, adjusted) -> noted.add(round + " " + hash + " " + records + " " + adjusted));
    }

    @Test
    void theOrganizerGetsTheFlagsTheReportAndItsFingerprint() {
        CommandResult result = service(request -> report()).analyse("R1");
        assertTrue(result.ok(), result.message());
        assertEquals("fairness of round R1: 2 flags; nothing was changed", result.message());
        assertEquals("low-agreement (idea): judges agree little on idea", result.data().get("flag-1"));
        assertEquals("missing-evaluations: 3 evaluations are missing", result.data().get("flag-2"));
        String json = CanonicalJson.write(report());
        assertEquals(json, result.data().get("report"));
        String hash = Fingerprints.sha256Hex(json.getBytes(StandardCharsets.UTF_8));
        assertEquals(hash, result.data().get("reportHash"));
        assertEquals("2", result.data().get("basedOnRecords"));
        assertEquals(List.of("R1 " + hash + " 2 true"), noted);
        assertEquals(FairnessInput.of(record(), "R1", 500), asked.get(0));
    }

    @Test
    void aDisconnectedDesignIsRememberedAsWithoutAnAdjustedRanking() {
        Map<String, Object> report = report();
        report.put("connected", false);
        assertTrue(service(request -> report).analyse("R1").ok());
        assertTrue(noted.get(0).endsWith(" false"));
    }

    @Test
    void aFailedAnalysisIsARefusalAndNothingIsRemembered() {
        CommandResult result = service(request -> {
            throw new BridgeClient.Failed("timed out");
        }).analyse("R1");
        assertFalse(result.ok());
        assertEquals("fairness analysis: timed out", result.message());
        assertEquals("no round R9", service(request -> report()).analyse("R9").message());
        assertEquals(List.of(), noted);
    }

    @Test
    void aReportOfAnotherShapeOrRoundIsRefused() {
        for (Map<String, Object> change : List.<Map<String, Object>>of(Map.of("roundId", "R2"), Map.of("connected", "yes"),
                Map.of("flags", "none"), Map.of("flags", List.of(5)))) {
            Map<String, Object> report = report();
            report.putAll(change);
            assertEquals("fairness analysis: the report cannot be read", service(request -> report).analyse("R1").message(), change.toString());
        }
        assertEquals(List.of(), noted);
    }

    @Test
    void aSlowAnalysisAnswersWorkingAndTheSameCommandLaterGetsTheReport() {
        List<Runnable> waiting = new ArrayList<>();
        List<Journal.Entry> entries = new ArrayList<>(record());
        FairnessService slow = new FairnessService(() -> List.copyOf(entries), request -> {
            asked.add(request);
            return report();
        }, (round, hash, records, adjusted) -> noted.add(round + " " + records), waiting::add);
        assertEquals(FairnessService.working("R1"), slow.analyse("R1"), "a remote call must not wait for the analysis");
        assertEquals(FairnessService.working("R1"), slow.analyse("R1"));
        assertEquals(1, waiting.size(), "a repeat does not start a second analysis");
        assertEquals("no round R9", slow.analyse("R9").message(), "the input is still checked at once");
        waiting.remove(0).run();
        assertEquals("fairness of round R1: 2 flags; nothing was changed", slow.analyse("R1").message());
        assertEquals(1, asked.size(), "the finished report is given again, not computed again");
        entries.add(entry(2, "round-closed", Map.of("roundId", "R1")));
        assertEquals(FairnessService.working("R1"), slow.analyse("R1"), "a grown record needs a new analysis");
        waiting.remove(0).run();
        assertEquals("3", slow.analyse("R1").data().get("basedOnRecords"));
        assertEquals(List.of("R1 2", "R1 3"), noted);
    }

    @Test
    void whileTheAnalysisThreadIsBusyTheCommandSaysWorkingAndCanBeSentAgain() {
        FairnessService busy = new FairnessService(FairnessServiceTest::record, request -> report(), (round, hash, records, adjusted) -> { },
                task -> {
                    throw new java.util.concurrent.RejectedExecutionException();
                });
        assertEquals(FairnessService.working("R1"), busy.analyse("R1"), "busy is not a failure: the tool asks again");
        java.util.List<Runnable> later = new java.util.ArrayList<>();
        boolean[] full = {true};
        FairnessService freed = new FairnessService(FairnessServiceTest::record, request -> report(), (round, hash, records, adjusted) -> { },
                task -> {
                    if (full[0]) {
                        throw new java.util.concurrent.RejectedExecutionException();
                    }
                    later.add(task);
                });
        assertEquals(FairnessService.working("R1"), freed.analyse("R1"));
        full[0] = false;
        assertEquals(FairnessService.working("R1"), freed.analyse("R1"), "a turned-away start left nothing marked as running");
        assertEquals(1, later.size(), "the next try starts the analysis");
    }

    @Test
    void withoutABridgeTheCommandSaysSo() {
        assertEquals("the fairness service is not set up on this server (FERFORGE_BRIDGE)", FairnessService.off().analyse("R1").message());
    }
}
