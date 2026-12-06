package tn.fss.ferforge.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Threat model T93: what a judge's app sees while the server restarts. */
class ResetProbeTest {

    @Test
    void longestCallAndTheOutageFromTheFirstFailureToTheFirstSuccessAfterIt() {
        List<ResetProbe.Call> calls = List.of(
                new ResetProbe.Call(0, 40, "ok"),
                new ResetProbe.Call(500, 45, "ok"),
                new ResetProbe.Call(1_000, 15_002, "ConnectException"), // waited for the answer until the limit
                new ResetProbe.Call(16_500, 5_001, "ConnectException"),
                new ResetProbe.Call(22_000, 900, "ok"),
                new ResetProbe.Call(23_000, 41, "ok"));
        List<String> summary = ResetProbe.summarize(calls);
        assertEquals("calls: 6, failed: 2", summary.get(0));
        assertEquals("longest single call: 15002 ms (ConnectException)", summary.get(1));
        assertEquals("first failed call started at +1000 ms; first success after it ended at +22900 ms; outage seen by the judge 21900 ms", summary.get(2));
        assertTrue(summary.get(3).startsWith("failures: ConnectException 2"));
    }

    @Test
    void noFailureMeansNoOutage() {
        List<String> summary = ResetProbe.summarize(List.of(new ResetProbe.Call(0, 40, "ok")));
        assertEquals("calls: 1, failed: 0", summary.get(0));
        assertEquals("no failed call", summary.get(2));
    }
}
