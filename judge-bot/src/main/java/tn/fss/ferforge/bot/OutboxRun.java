package tn.fss.ferforge.bot;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.judge.Delivery;
import tn.fss.ferforge.judge.JudgeClient;
import tn.fss.ferforge.judge.Outbox;

/**
 * The bot's outbox mode (design F5, F20, N7; ADR 0014): it signs one evaluation per team, a pause
 * apart, and lets the judge app's outbox and delivery send them. A server restart during the run can
 * then be watched from the judge's side: an evaluation made while the server is down waits, then
 * leaves; none is lost and none counts twice. Each line says when the evaluation was made, when the
 * server's answer came, and how many tries it took.
 */
final class OutboxRun {

    /** How the run waits between passes (tests do not wait). */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private final JudgeClient client;
    private final Outbox outbox;
    private final Delivery delivery;
    private final Random random;
    private final Sleeper sleeper;
    private final Map<String, Long> made = new LinkedHashMap<>();
    private final Map<String, Long> answered = new HashMap<>();

    OutboxRun(JudgeClient client, Outbox outbox, Delivery delivery, Random random, Sleeper sleeper) {
        this.client = client;
        this.outbox = outbox;
        this.delivery = delivery;
        this.random = random;
        this.sleeper = sleeper;
    }

    /** Signs one evaluation per team, then keeps sending until none waits or the patience runs out. */
    List<String> run(RoundView round, int most, long pauseMillis, long patienceMillis) throws Exception {
        for (TeamView team : round.teams().subList(0, Math.min(most, round.teams().size()))) {
            BotEvaluation.Evaluation evaluation = BotEvaluation.make(round.grid(), random);
            SignedScore score = client.sign(team.id(), evaluation.marks(), evaluation.words());
            long now = System.currentTimeMillis();
            outbox.add(score, now);
            made.put(score.scoreId(), now);
            pass();
            sleeper.sleep(pauseMillis);
        }
        long giveUpAt = System.currentTimeMillis() + patienceMillis;
        while (!outbox.waiting().isEmpty() && System.currentTimeMillis() < giveUpAt) {
            long wait = pass();
            sleeper.sleep(Math.max(50, Math.min(wait, giveUpAt - System.currentTimeMillis())));
        }
        return report();
    }

    private long pass() {
        long wait = delivery.sendWaiting();
        long now = System.currentTimeMillis();
        for (Outbox.Entry e : outbox.entries()) {
            if (e.state() != Outbox.State.WAITING) {
                answered.putIfAbsent(e.scoreId(), now);
            }
        }
        return wait;
    }

    private List<String> report() {
        List<String> lines = new ArrayList<>();
        lines.add("team  made (UTC)  answered (UTC)  waited s  tries  state  record entry");
        int received = 0;
        int ownTeam = 0;
        long longestWait = 0;
        int mostTries = 0;
        for (Outbox.Entry e : outbox.entries()) {
            Long madeAt = made.get(e.scoreId());
            if (madeAt == null) {
                continue; // left from another run
            }
            Long answeredAt = answered.get(e.scoreId());
            long waited = answeredAt == null ? -1 : answeredAt - madeAt;
            longestWait = Math.max(longestWait, waited);
            mostTries = Math.max(mostTries, e.tries());
            if (e.state() == Outbox.State.RECEIVED) {
                received++;
            } else if (e.reason().startsWith("conflict of interest")) {
                ownTeam++;
            }
            lines.add(String.format(Locale.ROOT, "%s  %s  %s  %s  %d  %s  %s", e.teamId(), time(madeAt),
                    answeredAt == null ? "no answer" : time(answeredAt), waited < 0 ? "-" : String.format(Locale.ROOT, "%.1f", waited / 1000.0),
                    e.tries(), e.state() == Outbox.State.REFUSED ? "refused: " + e.reason() : e.state().name().toLowerCase(Locale.ROOT),
                    e.receipt() == null ? "-" : String.valueOf(e.receipt().position())));
        }
        lines.add(String.format(Locale.ROOT, "received %d of %d (%d refused as own team), most tries %d, longest wait %.1f s",
                received, made.size(), ownTeam, mostTries, longestWait / 1000.0));
        return lines;
    }

    /** True when every evaluation was received, except the bot's own team. */
    boolean allReceived() {
        return outbox.entries().stream().filter(e -> made.containsKey(e.scoreId())).allMatch(e -> e.state() == Outbox.State.RECEIVED
                || (e.state() == Outbox.State.REFUSED && e.reason().startsWith("conflict of interest")));
    }

    private static String time(long millis) {
        return Instant.ofEpochMilli(millis).truncatedTo(ChronoUnit.SECONDS).toString();
    }
}
