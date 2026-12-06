package tn.fss.ferforge.load;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * What one load process runs (design N2): a slice of the organizer's codes file, how many of those
 * judges send heartbeats, and how fast they send evaluations.
 *
 * <p>Heartbeats: the server takes at most 5 packets a second from one address (threat model T40)
 * and a judge sends one every 2 s. Judges that enrolled together send in the same second, so the
 * worst second holds one packet per judge, and one more when a delayed heartbeat leaves late: one
 * process sends heartbeats for at most {@value #MAX_BEAT_JUDGES} judges. (A first version allowed 8,
 * from the average of 4 a second; the local run showed drops, because the limit counts each second,
 * not the average.) The server's limit is never raised for a
 * test (T90): a run with more judges spreads them over several processes with their own addresses,
 * or lets the others send evaluations only. Codes stay in memory: {@link #toString()} and every
 * error leave them out (T91).
 *
 * <p>Environment: {@code FERFORGE_HOST} (default localhost), {@code FERFORGE_JUDGE_FROM} (first
 * line of the codes file, counted from 0 after the header, default 0), {@code FERFORGE_JUDGE_COUNT}
 * (default the rest of the file), {@code FERFORGE_BEAT_JUDGES} (default as many as allowed),
 * {@code FERFORGE_PAUSE_MS} (mean pause between one judge's evaluations, default 2000; 0 sends at
 * once), {@code FERFORGE_START_AT} (epoch milliseconds at which every judge starts sending, so
 * several processes start together; default at once), {@code FERFORGE_STAY_S} (heartbeats after the
 * last evaluation, default 10), {@code FERFORGE_SEED}, {@code FERFORGE_OUT} (default load-judges.csv).
 */
record LoadPlan(String host, List<Judge> judges, int beatJudges, long pauseMillis, long startAtMillis, long stayMillis,
                long seed, Path out) {

    /** The judge app sends a heartbeat every 2 s (HeartbeatSender). */
    static final long BEAT_EVERY_MILLIS = 2_000;

    /** At most one packet per judge in any second, plus one late one: 4 + 1 = 5, the server's limit per address. */
    static final int MAX_BEAT_JUDGES = 4;

    /** A judge id and its one-time code; the code is never shown. */
    record Judge(String id, String code) {
        @Override
        public String toString() {
            return "Judge[id=" + id + "]";
        }
    }

    LoadPlan {
        judges = List.copyOf(judges);
    }

    static LoadPlan from(Map<String, String> env, List<String> codesLines) {
        List<Judge> all = new ArrayList<>();
        for (int i = 1; i < codesLines.size(); i++) { // line 1 is the header
            String text = codesLines.get(i).strip();
            if (text.isEmpty()) {
                continue;
            }
            String[] fields = text.split(",", -1);
            if (fields.length != 3 || fields[0].isBlank() || fields[2].isBlank()) {
                throw new IllegalArgumentException("codes file, line " + (i + 1) + ": expected judgeId,ownTeam,code");
            }
            all.add(new Judge(fields[0].strip(), fields[2].strip()));
        }
        int from = number(env, "FERFORGE_JUDGE_FROM", 0);
        int count = number(env, "FERFORGE_JUDGE_COUNT", Math.max(all.size() - from, 0));
        if (count < 1 || from + count > all.size()) {
            throw new IllegalArgumentException("the codes file has " + all.size() + " judges; asked for " + count
                    + " from position " + from);
        }
        List<Judge> judges = all.subList(from, from + count);
        int beat = number(env, "FERFORGE_BEAT_JUDGES", Math.min(count, MAX_BEAT_JUDGES));
        if (beat > MAX_BEAT_JUDGES) {
            throw new IllegalArgumentException("at most " + MAX_BEAT_JUDGES + " judges may send heartbeats from one process: "
                    + "the server takes 5 heartbeats a second from one address; run more processes on other addresses");
        }
        return new LoadPlan(env.getOrDefault("FERFORGE_HOST", "localhost"), judges, Math.min(beat, count),
                number(env, "FERFORGE_PAUSE_MS", 2000),
                Long.parseLong(env.getOrDefault("FERFORGE_START_AT", "0")),
                number(env, "FERFORGE_STAY_S", 10) * 1000L,
                Long.parseLong(env.getOrDefault("FERFORGE_SEED", String.valueOf(System.nanoTime()))),
                Path.of(env.getOrDefault("FERFORGE_OUT", "load-judges.csv")));
    }

    private static int number(Map<String, String> env, String name, int usual) {
        String text = env.getOrDefault(name, String.valueOf(usual)).strip();
        if (!text.matches("\\d{1,7}")) {
            throw new IllegalArgumentException(name + " must be a whole number");
        }
        return Integer.parseInt(text);
    }

    /** One judge's next pause: between half and one and a half times the mean, so judges do not move in step. */
    long nextPause(Random random) {
        return pauseMillis == 0 ? 0 : pauseMillis / 2 + (long) (random.nextDouble() * pauseMillis);
    }
}
