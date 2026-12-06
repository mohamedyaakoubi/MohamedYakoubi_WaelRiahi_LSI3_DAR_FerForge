package tn.fss.ferforge.server.fairness;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.server.core.Engine;
import tn.fss.ferforge.server.core.Journal;

/**
 * Runs the fairness analysis the organizer asked for (design F12, section 14). It reads a copy of
 * the record and calls the bridge without holding the engine's lock, so a slow analysis never holds
 * up a judge. The analysis may take longer than a remote call may last (15 s), so it runs on its own
 * thread: the command answers "working" at once, and the same command sent again gets the report
 * once it is there. A record that grew since then gets a new analysis. It changes no score and no ranking: it returns flags and the report, and tells the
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
    private final Executor runner;
    private final Map<String, CommandResult> results = new HashMap<>(); // round -> last result, keyed with the record size
    private final Map<String, String> keys = new HashMap<>();
    private final Set<String> running = new HashSet<>(); // rounds with an analysis under way

    FairnessService(Supplier<List<Journal.Entry>> record, Analysis analysis, Reports reports) {
        this(record, analysis, reports, Runnable::run);
    }

    FairnessService(Supplier<List<Journal.Entry>> record, Analysis analysis, Reports reports, Executor runner) {
        this.record = record;
        this.analysis = analysis;
        this.reports = reports;
        this.runner = runner;
    }

    public static FairnessService through(InetSocketAddress bridge, Journal journal, Engine engine) {
        // one analysis at a time, and none waiting: the organizer's tool sends the command again
        Executor one = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(),
                Thread.ofPlatform().name("fairness").daemon().factory());
        return new FairnessService(journal::entries, new BridgeClient(bridge, LIMIT, MAX_BYTES)::analyse, engine::noteFairnessReport, one);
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
        String key = roundId + "@" + entries.size();
        synchronized (this) {
            if (key.equals(keys.get(roundId)) && results.containsKey(roundId)) {
                return results.get(roundId);
            }
            if (running.contains(roundId)) { // an analysis of this round is under way, maybe of a shorter record
                return working(roundId);
            }
            running.add(roundId);
        }
        try {
            runner.execute(() -> finish(roundId, key, entries.size(), request));
        } catch (RejectedExecutionException e) {
            synchronized (this) {
                running.remove(roundId);
            }
            // the one analysis thread is still busy (or has just finished and not yet taken new work):
            // nothing was started, so the organizer's tool sends the command again
            return working(roundId);
        }
        synchronized (this) {
            return key.equals(keys.get(roundId)) && results.containsKey(roundId) ? results.get(roundId) : working(roundId);
        }
    }

    /** The last finished report of a round, as the organizer got it (for the AI summary, design F14 c). */
    public synchronized Optional<String> lastReport(String roundId) {
        CommandResult r = results.get(roundId);
        return r != null && r.ok() && r.data().containsKey("report") ? Optional.of(r.data().get("report")) : Optional.empty();
    }

    /** Tells the organizer's tool to send the same command again. */
    static CommandResult working(String roundId) {
        return CommandResult.done("fairness of round " + roundId + ": the analysis is running; send the command again",
                Map.of("state", "working"));
    }

    private void finish(String roundId, String key, int records, Map<String, Object> request) {
        CommandResult result = CommandResult.refused("fairness analysis: failed");
        try {
            result = report(roundId, records, request);
        } finally {
            synchronized (this) {
                results.put(roundId, result);
                keys.put(roundId, key);
                running.remove(roundId);
            }
        }
    }

    private CommandResult report(String roundId, int records, Map<String, Object> request) {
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
        reports.note(roundId, hash, records, connected);
        Map<String, String> data = new LinkedHashMap<>();
        for (int i = 0; i < flags.size(); i++) {
            Map<?, ?> flag = (Map<?, ?>) flags.get(i);
            String subject = "".equals(flag.get("subject")) ? "" : " (" + flag.get("subject") + ")";
            data.put("flag-" + (i + 1), flag.get("code") + subject + ": " + flag.get("message"));
        }
        data.put("report", json);
        data.put("reportHash", hash);
        data.put("basedOnRecords", String.valueOf(records));
        return CommandResult.done("fairness of round " + roundId + ": " + flags.size() + " flags; nothing was changed", data);
    }
}
