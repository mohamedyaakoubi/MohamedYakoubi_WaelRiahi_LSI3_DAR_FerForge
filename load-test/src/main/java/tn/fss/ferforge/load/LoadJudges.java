package tn.fss.ferforge.load;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import tn.fss.ferforge.bot.BotEvaluation;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.presence.Heartbeat;
import tn.fss.ferforge.judge.HeartbeatSender;
import tn.fss.ferforge.judge.JudgeClient;
import tn.fss.ferforge.messaging.BrokerUrls;
import tn.fss.ferforge.messaging.EventSubscriber;
import tn.fss.ferforge.messaging.PresenceEvent;
import tn.fss.ferforge.messaging.RankingEvent;
import tn.fss.ferforge.messaging.Topics;

/**
 * Many judges in one process (design N2), each on its own thread with its own key, as separate
 * laptops would be: enroll with a one-time code, read the open round, then evaluate every team once
 * in a random order with a valid, signed evaluation, sent through RMI. The first
 * {@link LoadPlan#beatJudges()} judges also send a signed heartbeat every 2 s. One JMS subscriber
 * per process listens to the ranking topic, as a room screen does. Presence is the organizer's alone
 * (threat model T117): with {@code FERFORGE_ORGANIZER_PROFILE} set, the process asks for it every 2 s
 * with the organizer's signed command, as the console does; without it, presence is not measured. Everything goes to an {@link EventLog}; {@link LoadReport} computes the numbers.
 *
 * <p>The codes file is the organizer tool's CSV ({@code FERFORGE_CODES_FILE}); its codes never leave
 * memory except to the server.
 */
final class LoadJudges {

    private LoadJudges() {}

    static int run(Map<String, String> env) throws Exception {
        Path codesFile = Path.of(env.getOrDefault("FERFORGE_CODES_FILE", "codes.csv"));
        LoadPlan plan = LoadPlan.from(env, Files.readAllLines(codesFile, StandardCharsets.UTF_8));
        String source = env.getOrDefault("FERFORGE_SOURCE", "judges");
        Set<String> mine = ConcurrentHashMap.newKeySet();
        plan.judges().forEach(j -> mine.add(j.id()));
        Set<String> shownPresent = ConcurrentHashMap.newKeySet();
        AtomicReference<Map<String, Long>> lastDropped = new AtomicReference<>(Map.of());
        System.out.println(source + ": " + plan.judges().size() + " judges, " + plan.beatJudges()
                + " with heartbeats, mean pause " + plan.pauseMillis() + " ms, seed " + plan.seed());

        try (EventLog log = EventLog.open(plan.out(), source);
             EventSubscriber rankings = new EventSubscriber(BrokerUrls.reconnecting(plan.host(), BrokerUrls.PORT), Topics.RANKING,
                     json -> log.add(EventLog.RANKING, "jms", String.valueOf(RankingEvent.fromJson(json).seq()), ""));
             PresencePoll presence = PresencePoll.start(env, plan.host(), json -> {
                 PresenceEvent event = PresenceEvent.fromJson(json);
                 for (PresenceEvent.Judge judge : event.judges()) {
                     if (judge.online() && mine.contains(judge.judgeId()) && shownPresent.add(judge.judgeId())) {
                         log.add(EventLog.PRESENCE, judge.judgeId(), "online", String.valueOf(judge.secondsSinceLastSeen()));
                     }
                 }
                 lastDropped.set(event.dropped());
             })) {
            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < plan.judges().size(); i++) {
                LoadPlan.Judge judge = plan.judges().get(i);
                boolean beats = i < plan.beatJudges();
                Random random = new Random(plan.seed() + i);
                Thread thread = Thread.ofPlatform().name("judge-" + judge.id()).start(() -> oneJudge(plan, judge, beats, random, log));
                threads.add(thread);
            }
            for (Thread thread : threads) {
                thread.join();
            }
            lastDropped.get().forEach((reason, count) -> log.add(EventLog.DROPPED, "server", reason, String.valueOf(count)));
        }
        System.out.println(source + ": done, log in " + plan.out());
        return 0;
    }

    private static void oneJudge(LoadPlan plan, LoadPlan.Judge judge, boolean beats, Random random, EventLog log) {
        ClientIdentity identity = ClientIdentity.inMemory();
        HeartbeatSender heartbeats = null;
        try {
            JudgeClient client = JudgeClient.connect(plan.host(), 1099, identity);
            EnrollResult enrolled = client.enroll(judge.code());
            if (!enrolled.accepted()) {
                log.add(EventLog.ERROR, judge.id(), "enroll", enrolled.reason());
                return;
            }
            RoundView round = client.round();
            if (!round.open() || round.grid() == null) {
                log.add(EventLog.ERROR, judge.id(), "round", "no open round");
                return;
            }
            if (beats) {
                heartbeats = new HeartbeatSender(new InetSocketAddress(plan.host(), Heartbeat.PORT), identity, System::currentTimeMillis);
                log.add(EventLog.BEAT, judge.id(), "", "");
                heartbeats.start(); // the first heartbeat leaves at once
            }
            long wait = plan.startAtMillis() - System.currentTimeMillis();
            if (wait > 0) {
                Thread.sleep(wait);
            }
            List<TeamView> teams = new ArrayList<>(round.teams());
            Collections.shuffle(teams, random);
            for (TeamView team : teams) {
                BotEvaluation.Evaluation evaluation = BotEvaluation.make(round.grid(), random);
                log.add(EventLog.SEND, judge.id(), team.id(), "");
                long start = System.nanoTime();
                try {
                    JudgeClient.SendResult sent = client.send(team.id(), evaluation.marks(), evaluation.words());
                    double millis = (System.nanoTime() - start) / 1e6;
                    if (sent.receipt().accepted() && sent.receiptVerified()) {
                        String position = String.valueOf(sent.receipt().position());
                        log.add(EventLog.RECEIPT, judge.id(), position, String.format(java.util.Locale.ROOT, "%.2f", millis));
                        log.add(EventLog.CALL, judge.id(), position, String.valueOf(sent.roundTripMillis()));
                    } else {
                        log.add(EventLog.REFUSED, judge.id(), team.id(),
                                sent.receipt().accepted() ? "receipt not verified" : sent.receipt().reason());
                    }
                } catch (Exception e) {
                    log.add(EventLog.ERROR, judge.id(), "send", e.getClass().getSimpleName());
                }
                Thread.sleep(plan.nextPause(random));
            }
            Thread.sleep(plan.stayMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.add(EventLog.ERROR, judge.id(), "start", e.getClass().getSimpleName());
        } finally {
            if (heartbeats != null) {
                heartbeats.close();
            }
        }
    }
}
