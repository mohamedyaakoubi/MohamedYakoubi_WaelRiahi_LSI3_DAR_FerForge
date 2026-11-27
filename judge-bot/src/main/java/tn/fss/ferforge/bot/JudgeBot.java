package tn.fss.ferforge.bot;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.judge.JudgeClient;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/**
 * A judge without a window (design F20). It enrolls with a one-time code, then sends real signed
 * scores through RMI and measures two delays for N1: from "send" until the server's signed receipt
 * is back, and from "send" until the ranking that includes the score arrives through JMS, which is
 * what a projector shows. The enrollment code comes from the environment and is never printed.
 *
 * <p>Environment: {@code FERFORGE_HOST} (server address, default localhost),
 * {@code FERFORGE_ENROLL_CODE} (required), {@code FERFORGE_TEAM} (default team-A),
 * {@code FERFORGE_SCORES} (default 20), {@code FERFORGE_PAUSE_MS} (pause between scores, default
 * 250), {@code FERFORGE_RESULT} (results file, default judge-bot-result.txt).
 */
public final class JudgeBot {

    private static final long EVENT_WAIT_MILLIS = 5_000;

    private JudgeBot() {}

    public static void main(String[] args) throws Exception {
        SerialFilters.installJvmFilter();
        Map<String, String> env = System.getenv();
        String host = env.getOrDefault("FERFORGE_HOST", "localhost");
        String code = env.getOrDefault("FERFORGE_ENROLL_CODE", "").trim();
        if (code.isEmpty()) {
            System.err.println("Set FERFORGE_ENROLL_CODE to a judge's one-time enrollment code.");
            System.exit(2);
        }
        String team = env.getOrDefault("FERFORGE_TEAM", "team-A");
        int scores = Integer.parseInt(env.getOrDefault("FERFORGE_SCORES", "20"));
        long pauseMillis = Long.parseLong(env.getOrDefault("FERFORGE_PAUSE_MS", "250"));
        Path resultFile = Path.of(env.getOrDefault("FERFORGE_RESULT", "judge-bot-result.txt"));

        List<String> lines = new ArrayList<>();
        lines.add("Fer forge judge bot, " + Instant.now().truncatedTo(ChronoUnit.SECONDS));
        lines.add("server: " + host + ", team: " + team + ", scores to send: " + scores + ", pause: " + pauseMillis + " ms");

        Delays toReceipt = new Delays();
        Delays toRanking = new Delays();
        int accepted = 0;
        int verified = 0;
        Map<Long, Long> arrivals = new ConcurrentHashMap<>();
        try (EventSubscriber subscriber = new EventSubscriber("tcp://" + host + ":61616", Topics.RANKING,
                json -> arrivals.put(RankingEvent.fromJson(json).seq(), System.nanoTime()))) {
            JudgeClient client = JudgeClient.connect(host, 1099, ClientIdentity.inMemory());
            EnrollResult enrolled = client.enroll(code, "judge bot");
            if (!enrolled.accepted()) {
                System.err.println("Enrollment refused: " + enrolled.reason());
                System.exit(3);
            }
            lines.add("enrolled as " + enrolled.judgeId());
            lines.add("#  send-to-receipt ms  send-to-ranking ms  record position  receipt verified");
            for (int i = 1; i <= scores; i++) {
                long start = System.nanoTime();
                JudgeClient.SendResult sent = client.send(team, 50 + (i % 50));
                double receiptMillis = (System.nanoTime() - start) / 1e6;
                if (!sent.receipt().accepted()) {
                    lines.add(i + "  refused: " + sent.receipt().reason());
                    continue;
                }
                accepted++;
                toReceipt.add(receiptMillis);
                if (sent.receiptVerified()) {
                    verified++;
                }
                Long arrival = waitForEvent(arrivals, sent.receipt().position() + 1);
                double rankingMillis = arrival == null ? Double.NaN : (arrival - start) / 1e6;
                if (arrival != null) {
                    toRanking.add(rankingMillis);
                }
                lines.add(String.format(Locale.ROOT, "%d  %.1f  %s  %d  %s", i, receiptMillis,
                        arrival == null ? "not received" : String.format(Locale.ROOT, "%.1f", rankingMillis),
                        sent.receipt().position(), sent.receiptVerified() ? "yes" : "NO"));
                Thread.sleep(pauseMillis);
            }
        }
        lines.add(String.format(Locale.ROOT, "accepted %d of %d, receipts verified %d, rankings received %d",
                accepted, scores, verified, toRanking.count()));
        lines.add("send-to-receipt ms: " + toReceipt.summary());
        lines.add("send-to-ranking ms: " + toRanking.summary());
        Files.write(resultFile, lines, StandardCharsets.UTF_8);
        lines.subList(lines.size() - 3, lines.size()).forEach(System.out::println);
        boolean allGood = accepted == scores && verified == scores && toRanking.count() == scores;
        System.exit(allGood ? 0 : 1);
    }

    /** The ranking for a score carries that score's record position plus one (RankingEvent). */
    private static Long waitForEvent(Map<Long, Long> arrivals, long seq) throws InterruptedException {
        long deadline = System.nanoTime() + EVENT_WAIT_MILLIS * 1_000_000L;
        while (System.nanoTime() < deadline) {
            Long at = arrivals.get(seq);
            if (at != null) {
                return at;
            }
            Thread.sleep(1);
        }
        return null;
    }
}
