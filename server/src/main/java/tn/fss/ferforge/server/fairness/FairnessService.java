package tn.fss.ferforge.server.fairness;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.Journal;

/**
 * Runs the fairness analysis the organizer asked for (design F12, section 13). It reads a copy of
 * the record and calls the bridge without holding the engine's lock, so a slow analysis never holds
 * up a judge. It changes no score and no ranking: it returns flags and the report, and tells the
 * engine the report's fingerprint, the only ones a ranking choice may cite (threat model T57).
 */
public final class FairnessService {

    /** Sends a request to the fairness service and returns its report. */
    public interface Analysis {
        Map<String, Object> analyse(Map<String, Object> request) throws BridgeClient.Failed;
    }

    /** Remembers the last report of a round: its fingerprint and how many records it was made from. */
    public interface Reports {
        void note(String roundId, String reportHash, long basedOnRecords, boolean adjustedKnown);
    }

    private static final int BOOTSTRAP_RUNS = 500;
    private static final Duration LIMIT = Duration.ofSeconds(90);
    private static final int MAX_BYTES = 4 * 1024 * 1024;

    private final Supplier<List<Journal.Entry>> record;
    private final Analysis analysis; // null when no bridge is set up
    private final Reports reports;

    FairnessService(Supplier<List<Journal.Entry>> record, Analysis analysis, Reports reports) {
        this.record = record;
        this.analysis = analysis;
        this.reports = reports;
    }

    public static FairnessService through(InetSocketAddress bridge, Journal journal, Engine engine) {
        return new FairnessService(journal::entries, new BridgeClient(bridge, LIMIT, MAX_BYTES)::analyse, engine::noteFairnessReport);
    }

    /** A server without a bridge: everything works but the analysis. */
    public static FairnessService off() {
        return new FairnessService(null, null, null);
    }

    public CommandResult analyse(String roundId) {
        if (analysis == null) {
            return CommandResult.refused("the fairness service is not set up on this server (FERFORGE_BRIDGE)");
        }
        List<Journal.Entry> entries = record.get();
        Map<String, Object> request;
        try {
            request = FairnessInput.of(entries, roundId, BOOTSTRAP_RUNS);
        } catch (IllegalArgumentException e) {
            return CommandResult.refused(e.getMessage());
        }
        Map<String, Object> report;
        try {
            report = analysis.analyse(request);
        } catch (BridgeClient.Failed e) {
            return CommandResult.refused("fairness analysis: " + e.getMessage());
        }
        if (!roundId.equals(report.get("roundId")) || !(report.get("connected") instanceof Boolean connected)
                || !(report.get("flags") instanceof List<?> flags) || !flags.stream().allMatch(Map.class::isInstance)) {
            return CommandResult.refused("fairness analysis: the report cannot be read");
        }
        String json = CanonicalJson.write(report);
        String hash = Fingerprints.sha256Hex(json.getBytes(StandardCharsets.UTF_8));
        reports.note(roundId, hash, entries.size(), connected);
        Map<String, String> data = new LinkedHashMap<>();
        for (int i = 0; i < flags.size(); i++) {
            Map<?, ?> flag = (Map<?, ?>) flags.get(i);
            String subject = "".equals(flag.get("subject")) ? "" : " (" + flag.get("subject") + ")";
            data.put("flag-" + (i + 1), flag.get("code") + subject + ": " + flag.get("message"));
        }
        data.put("report", json);
        data.put("reportHash", hash);
        data.put("basedOnRecords", String.valueOf(entries.size()));
        return CommandResult.done("fairness of round " + roundId + ": " + flags.size() + " flags; nothing was changed", data);
    }
}
