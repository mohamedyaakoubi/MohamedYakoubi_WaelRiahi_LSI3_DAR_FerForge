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
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.security.SerialFilters;
import tn.fss.ferforge.judge.Delivery;
import tn.fss.ferforge.judge.JudgeClient;
import tn.fss.ferforge.judge.Outbox;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/**
 * A judge without a window (design F20). It enrolls with a one-time code, reads the open round and
 * its grid, and evaluates each team once with a valid evaluation ({@link BotEvaluation}), signed and
 * sent through RMI. By default it measures two delays for N1: from "send" until the server's signed
 * receipt is back, and from "send" until the ranking that includes the evaluation arrives through
 * JMS, which is what a projector shows. With an outbox folder it sends through the judge app's
 * outbox instead ({@link OutboxRun}), to watch a server restart from the judge's side. The
 * enrollment code comes from the environment and is never printed.
 *
 * <p>Environment: {@code FERFORGE_HOST} (server address, default localhost),
 * {@code FERFORGE_ENROLL_CODE} (required), {@code FERFORGE_SCORES} (at most this many evaluations,
 * default every team), {@code FERFORGE_PAUSE_MS} (pause between evaluations, default 250),
 * {@code FERFORGE_SEED} (random seed, written in the results so a run can be replayed),
 * {@code FERFORGE_RESULT} (results file, default judge-bot-result.txt), {@code FERFORGE_OUTBOX_DIR}
 * (outbox mode) and {@code FERFORGE_PATIENCE_S} (how long the outbox mode keeps sending, default 180).
 */
public final class JudgeBot {

    private static final long EVENT_WAIT_MILLIS = 5_000;

    /** Stops the run with an exit code and a message for the person running it. */
    private static final class Stop extends Exception {
        final int exitCode;

        Stop(int exitCode, String message) {
            super(message);
            this.exitCode = exitCode;
        }
    }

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
        int most = Integer.parseInt(env.getOrDefault("FERFORGE_SCORES", String.valueOf(Integer.MAX_VALUE)));
        long pauseMillis = Long.parseLong(env.getOrDefault("FERFORGE_PAUSE_MS", "250"));
        long seed = Long.parseLong(env.getOrDefault("FERFORGE_SEED", String.valueOf(System.nanoTime())));
        Path resultFile = Path.of(env.getOrDefault("FERFORGE_RESULT", "judge-bot-result.txt"));
        String outboxDir = env.getOrDefault("FERFORGE_OUTBOX_DIR", "").trim();
        long patienceMillis = Long.parseLong(env.getOrDefault("FERFORGE_PATIENCE_S", "180")) * 1000;
        Random random = new Random(seed);

        List<String> lines = new ArrayList<>();
        lines.add("Fer forge judge bot, " + Instant.now().truncatedTo(ChronoUnit.SECONDS));
        lines.add("server: " + host + ", pause: " + pauseMillis + " ms, seed: " + seed + (outboxDir.isEmpty() ? "" : ", outbox mode"));
        int exit;
        try {
            exit = outboxDir.isEmpty() ? measure(host, code, most, pauseMillis, random, lines)
                    : withOutbox(host, code, most, pauseMillis, patienceMillis, random, Path.of(outboxDir), lines);
        } catch (Stop stop) {
            System.err.println(stop.getMessage());
            exit = stop.exitCode;
        }
        Files.write(resultFile, lines, StandardCharsets.UTF_8);
        lines.subList(Math.max(0, lines.size() - 3), lines.size()).forEach(System.out::println);
        System.exit(exit);
    }

    /** Enrolls and reads the open round. */
    private static RoundView start(JudgeClient client, String code, List<String> lines) throws Exception {
        EnrollResult enrolled = client.enroll(code);
        if (!enrolled.accepted()) {
            throw new Stop(3, "Enrollment refused: " + enrolled.reason());
        }
        RoundView round = client.round();
        if (!round.open() || round.grid() == null) {
            throw new Stop(4, "No round is open.");
        }
        lines.add("enrolled as " + enrolled.judgeId() + ", round " + round.roundId() + ", grid " + round.grid().id());
        return round;
    }

    private static int withOutbox(String host, String code, int most, long pauseMillis, long patienceMillis, Random random,
                                  Path folder, List<String> lines) throws Exception {
        JudgeClient client = JudgeClient.connect(host, 1099, ClientIdentity.inMemory());
        RoundView round = start(client, code, lines);
        Outbox outbox = Outbox.open(folder.resolve("judge-bot-outbox.json"));
        Delivery delivery = new Delivery(outbox, null, () -> JudgeClient.lookUp(host, 1099), client::pinnedServerKey,
                random::nextDouble);
        OutboxRun run = new OutboxRun(client, outbox, delivery, random, Thread::sleep);
        lines.addAll(run.run(round, most, pauseMillis, patienceMillis));
        return run.allReceived() ? 0 : 1;
    }

    private static int measure(String host, String code, int most, long pauseMillis, Random random, List<String> lines)
            throws Exception {
        Delays toReceipt = new Delays();
        Delays toRanking = new Delays();
        int attempted = 0;
        int accepted = 0;
        int verified = 0;
        int conflicts = 0;
        Map<Long, Long> arrivals = new ConcurrentHashMap<>();
        try (EventSubscriber subscriber = new EventSubscriber("tcp://" + host + ":61616", Topics.RANKING,
                json -> arrivals.put(RankingEvent.fromJson(json).seq(), System.nanoTime()))) {
            JudgeClient client = JudgeClient.connect(host, 1099, ClientIdentity.inMemory());
            RoundView round = start(client, code, lines);
            lines.add("team  send-to-receipt ms  send-to-ranking ms  record position  receipt verified");
            for (TeamView team : round.teams().subList(0, Math.min(most, round.teams().size()))) {
                attempted++;
                BotEvaluation.Evaluation evaluation = BotEvaluation.make(round.grid(), random);
                long start = System.nanoTime();
                JudgeClient.SendResult sent = client.send(team.id(), evaluation.marks(), evaluation.words());
                double receiptMillis = (System.nanoTime() - start) / 1e6;
                if (!sent.receipt().accepted()) {
                    if (sent.receipt().reason().startsWith("conflict of interest")) {
                        conflicts++; // the bot's own team: refused on purpose
                    }
                    lines.add(team.id() + "  refused: " + sent.receipt().reason());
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
                lines.add(String.format(Locale.ROOT, "%s  %.1f  %s  %d  %s", team.id(), receiptMillis,
                        arrival == null ? "not received" : String.format(Locale.ROOT, "%.1f", rankingMillis),
                        sent.receipt().position(), sent.receiptVerified() ? "yes" : "NO"));
                Thread.sleep(pauseMillis);
            }
        }
        lines.add(String.format(Locale.ROOT, "accepted %d of %d (%d refused as own team), receipts verified %d, rankings received %d",
                accepted, attempted, conflicts, verified, toRanking.count()));
        lines.add("send-to-receipt ms: " + toReceipt.summary());
        lines.add("send-to-ranking ms: " + toRanking.summary());
        boolean allGood = accepted + conflicts == attempted && verified == accepted && toRanking.count() == accepted;
        return allGood ? 0 : 1;
    }

    /** The ranking for an evaluation carries that evaluation's record position plus one (RankingEvent). */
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
