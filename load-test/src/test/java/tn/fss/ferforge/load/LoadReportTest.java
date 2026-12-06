package tn.fss.ferforge.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** N1, N2: the delays and errors computed from the lines every load process wrote. */
class LoadReportTest {

    private static EventLog.Line line(long millis, String source, String kind, String who, String key, String value) {
        return new EventLog.Line(millis * 1000, source, kind, who, key, value);
    }

    private static final List<EventLog.Line> RUN = List.of(
            // judges process 1: judge-01 enrols, beats, sends one evaluation (record position 5)
            line(0, "judges-1", EventLog.BEAT, "judge-01", "", ""),
            line(1_500, "judges-1", EventLog.PRESENCE, "judge-01", "online", "0"),
            line(10_000, "judges-1", EventLog.SEND, "judge-01", "team-a", ""),
            line(10_040, "judges-1", EventLog.RECEIPT, "judge-01", "5", "40.0"),
            line(10_040, "judges-1", EventLog.CALL, "judge-01", "5", "31"),
            line(10_060, "judges-1", EventLog.RANKING, "jms", "6", ""),
            // judges process 2: judge-02 sends one (position 7) whose ranking never comes, and one refused
            line(20_000, "judges-2", EventLog.SEND, "judge-02", "team-a", ""),
            line(20_080, "judges-2", EventLog.RECEIPT, "judge-02", "7", "80.0"),
            line(20_080, "judges-2", EventLog.CALL, "judge-02", "7", "70"),
            line(20_100, "judges-2", EventLog.REFUSED, "judge-02", "team-b", "round closed"),
            line(20_200, "judges-2", EventLog.ERROR, "judge-02", "send", "ConnectException"),
            line(25_000, "judges-2", EventLog.DROPPED, "server", "too many from one address", "3"),
            line(26_000, "judges-1", EventLog.DROPPED, "server", "too many from one address", "1"),
            // two viewers: both get position 5's ranking, viewer-2 also position 7's; viewer-2 closes
            line(1, "viewers", EventLog.WS_OPEN, "viewer-1", "", ""),
            line(2, "viewers", EventLog.WS_OPEN, "viewer-2", "", ""),
            line(10_070, "viewers", EventLog.WS_EVENT, "viewer-1", "6", ""),
            line(10_090, "viewers", EventLog.WS_EVENT, "viewer-2", "6", ""),
            line(20_110, "viewers", EventLog.WS_EVENT, "viewer-2", "8", ""),
            line(9_000, "viewers", EventLog.WS_EVENT, "viewer-1", "3", ""), // catch-up of an older ranking: no receipt
            line(30_000, "viewers", EventLog.WS_CLOSED, "viewer-2", "1006", ""),
            line(5_000, "viewers", EventLog.HTTP, "viewer-1", "/api/ranking", "200:12.5"),
            line(6_000, "viewers", EventLog.HTTP, "viewer-2", "/api/ranking", "429:3.0"));

    private static String find(List<String> report, String start) {
        return report.stream().filter(l -> l.startsWith(start)).findFirst().orElse("missing: " + start);
    }

    @Test
    void scoreToRankingDelaysJoinEachReceiptToTheRankingOfItsOwnProcess() {
        List<String> report = LoadReport.summarize(RUN, List.of());
        assertEquals("send to receipt ms: median 40.0, p95 80.0, max 80.0 (n=2)", find(report, "send to receipt"));
        assertEquals("submit call alone (RMI) ms: median 31.0, p95 70.0, max 70.0 (n=2)", find(report, "submit call alone"));
        assertEquals("receipt to ranking (JMS) ms: median 20.0, p95 20.0, max 20.0 (n=1)", find(report, "receipt to ranking (JMS)"));
        assertEquals("send to ranking (JMS) ms: median 60.0, p95 60.0, max 60.0 (n=1)", find(report, "send to ranking (JMS)"));
        assertEquals("rankings missing (JMS): 1 of 2", find(report, "rankings missing (JMS)"));
    }

    @Test
    void webSocketDelaysAreCountedFromTheReceiptForEveryViewer() {
        List<String> report = LoadReport.summarize(RUN, List.of());
        assertEquals("receipt to ranking (WebSocket) ms: median 30.0, p95 50.0, max 50.0 (n=3)",
                find(report, "receipt to ranking (WebSocket)"));
        assertEquals("WebSocket rankings received: 3 of 4 expected (2 viewers x 2 accepted evaluations)",
                find(report, "WebSocket rankings received"));
        assertEquals("WebSocket connections: 2 opened, 1 closed before the end (codes: 1006)", find(report, "WebSocket connections"));
    }

    @Test
    void heartbeatToPresenceAndTheDropsTheServerReported() {
        List<String> report = LoadReport.summarize(RUN, List.of());
        assertEquals("first heartbeat to shown present ms: median 1500.0, p95 1500.0, max 1500.0 (n=1)",
                find(report, "first heartbeat to shown present"));
        assertEquals("heartbeats dropped by the server: too many from one address 3", find(report, "heartbeats dropped"));
    }

    @Test
    void errorsRefusalsAndHttpReads() {
        List<String> report = LoadReport.summarize(RUN, List.of());
        assertEquals("evaluations: 2 sent, 2 accepted, 1 refused (round closed 1), 1 errors (send ConnectException 1)",
                find(report, "evaluations:"));
        assertEquals("HTTP reads: 2 (200: 1, 429: 1); 200 answers ms: median 12.5, p95 12.5, max 12.5 (n=1)",
                find(report, "HTTP reads"));
    }

    @Test
    void containerStatsGivePeakAndMeanCpuAndPeakMemory() {
        List<String> stats = List.of(
                "1765000000,ferforge-server,12.50%,180.4MiB / 768MiB",
                "1765000001,ferforge-server,47.10%,210MiB / 768MiB",
                "1765000002,ferforge-server,--,--",
                "1765000001,ferforge-gateway,3.00%,1.5GiB / 2GiB",
                "1765000001,load-judges-1,1.00%,900KiB / 1GiB");
        List<String> report = LoadReport.summarize(List.of(), stats);
        assertEquals("ferforge-server: CPU mean 29.8%, peak 47.1%; memory peak 210.0 MiB (2 samples)", find(report, "ferforge-server:"));
        assertEquals("ferforge-gateway: CPU mean 3.0%, peak 3.0%; memory peak 1536.0 MiB (1 samples)", find(report, "ferforge-gateway:"));
        assertTrue(find(report, "load-judges-1:").contains("memory peak 0.9 MiB"));
    }

    @Test
    void memorySizesInEveryUnitDockerPrints() {
        assertEquals(0.5, LoadReport.mebibytes("512KiB"), 1e-9);
        assertEquals(2048.0, LoadReport.mebibytes("2GiB"), 1e-9);
        assertEquals(1.0, LoadReport.mebibytes("1048576B"), 1e-9);
        assertEquals(3.5, LoadReport.mebibytes("3.5MiB"), 1e-9);
        assertTrue(Double.isNaN(LoadReport.mebibytes("--")));
    }
}
