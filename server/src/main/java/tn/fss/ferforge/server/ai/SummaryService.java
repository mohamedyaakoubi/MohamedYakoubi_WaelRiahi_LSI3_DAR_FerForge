package tn.fss.ferforge.server.ai;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
import java.util.function.Function;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * A plain-words summary of a round's fairness analysis for the organizer (design F14 c, F13;
 * threat model T71 to T73). The figures come from the last report the code computed; the model only
 * puts them into sentences, and a summary with a number that is not one of them is refused. No
 * judge's id goes to the model. Like the other helpers it answers "working" at once.
 */
public final class SummaryService {

    /** The AI helper that writes the summary (AiHelpers::summarize). */
    @FunctionalInterface
    public interface Writer {
        AiHelpers.Summary summarize(String requestId, Map<String, String> figures) throws Exception;
    }

    private final Function<String, Optional<String>> reports; // null when the AI is off
    private final Writer writer;
    private final Executor runner;
    private final Map<String, CommandResult> results = new HashMap<>(); // report fingerprint -> result
    private final Set<String> running = new HashSet<>();

    SummaryService(Function<String, Optional<String>> reports, Writer writer, Executor runner) {
        this.reports = reports;
        this.writer = writer;
        this.runner = runner;
    }

    public static SummaryService through(AiHelpers helpers, Function<String, Optional<String>> reports) {
        Executor one = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>(),
                Thread.ofPlatform().name("summary").daemon().factory());
        return new SummaryService(reports, helpers::summarize, one);
    }

    public static SummaryService off() {
        return new SummaryService(null, null, null);
    }

    static CommandResult working(String roundId) {
        return CommandResult.done("summary of round " + roundId + ": the AI is writing; send the command again", Map.of("state", "working"));
    }

    public CommandResult summarize(String roundId) {
        if (reports == null) {
            return CommandResult.refused("the AI helper is not set up on this server");
        }
        Optional<String> report = reports.apply(roundId);
        if (report.isEmpty()) {
            return CommandResult.refused("run the fairness analysis of round " + roundId + " first");
        }
        String key = Fingerprints.sha256Hex(report.get().getBytes(StandardCharsets.UTF_8));
        Map<String, String> figures = figures(CanonicalJson.read(report.get()));
        synchronized (this) {
            if (results.containsKey(key)) {
                return results.get(key);
            }
            if (running.contains(key)) {
                return working(roundId);
            }
            running.add(key);
        }
        try {
            runner.execute(() -> finish(roundId, key, figures));
        } catch (RejectedExecutionException e) {
            synchronized (this) {
                running.remove(key);
            }
            return CommandResult.refused("another summary is being written; try again when it is done");
        }
        synchronized (this) {
            return results.getOrDefault(key, working(roundId));
        }
    }

    private void finish(String roundId, String key, Map<String, String> figures) {
        CommandResult result = CommandResult.refused("the AI summary failed; read the report itself");
        try {
            AiHelpers.Summary s = writer.summarize(key, figures);
            result = s.accepted()
                    ? CommandResult.done("summary of round " + roundId, Map.of("summary", s.text(), "label", s.label()))
                    : CommandResult.refused("the AI summary was refused: " + s.reason());
        } catch (BudgetExceeded e) {
            result = CommandResult.refused("the AI helper is off for now (a spending cap is reached)");
        } catch (Exception e) {
            result = CommandResult.refused("the AI summary could not be read; read the report itself");
        } finally {
            synchronized (this) {
                results.put(key, result);
                running.remove(key);
            }
        }
    }

    /**
     * The figures a summary may use, named in words and in points (a mark of 25 tenths is 2.5
     * points). Judges are left out: their ids never go to the model (T72).
     */
    @SuppressWarnings("unchecked")
    static Map<String, String> figures(Map<String, Object> report) {
        Map<String, String> f = new LinkedHashMap<>();
        int evaluations = 0;
        for (Map<String, Object> t : (List<Map<String, Object>>) report.getOrDefault("teams", List.of())) {
            String team = "team " + t.get("teamId");
            evaluations += ((Number) t.get("evaluations")).intValue();
            f.put(team + " evaluations", plain(t.get("evaluations")));
            if (Boolean.TRUE.equals(t.get("rawKnown"))) {
                f.put(team + " raw average (points)", points(t.get("rawMean")));
                f.put(team + " raw rank", plain(t.get("rawRank")));
            }
            if (Boolean.TRUE.equals(t.get("adjustedKnown"))) {
                f.put(team + " adjusted average (points)", points(t.get("adjusted")));
                f.put(team + " adjusted rank", plain(t.get("adjustedRank")));
            }
            f.put(team + " best likely rank", plain(t.get("rankLow")));
            f.put(team + " worst likely rank", plain(t.get("rankHigh")));
        }
        f.put("evaluations in the round", String.valueOf(evaluations));
        for (Map<String, Object> c : (List<Map<String, Object>>) report.getOrDefault("criteria", List.of())) {
            if (Boolean.TRUE.equals(c.get("alphaKnown"))) {
                f.put("agreement of judges on " + c.get("criterionId") + " (alpha, 1 is full agreement)", plain(c.get("alpha")));
            }
        }
        f.put("missing evaluations", plain(report.get("missingCount")));
        return f;
    }

    private static String plain(Object number) {
        return new BigDecimal(String.valueOf(number)).stripTrailingZeros().toPlainString();
    }

    private static String points(Object tenths) {
        return new BigDecimal(String.valueOf(tenths)).movePointLeft(1).stripTrailingZeros().toPlainString();
    }
}
