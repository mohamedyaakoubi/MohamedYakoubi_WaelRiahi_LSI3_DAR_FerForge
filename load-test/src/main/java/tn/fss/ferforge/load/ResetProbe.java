package tn.fss.ferforge.load;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.judge.JudgeClient;

/**
 * What a judge's app sees while the server restarts (threat model T93): one read call every
 * {@code FERFORGE_EVERY_MS} (default 500) for {@code FERFORGE_DURATION_S} (default 120), each timed,
 * and after a failure the service is looked up again through JNDI, as the judge app's delivery does.
 * Runs with the RMI time limits every client program installs ({@code RmiTimeouts}). Needs no code
 * and no key: the round view is public to judges.
 */
final class ResetProbe {

    /** One call: when it started (ms since the probe began), how long it took, and "ok" or the error. */
    record Call(long startMillis, long durationMillis, String outcome) {
        boolean ok() {
            return outcome.equals("ok");
        }
    }

    private ResetProbe() {}

    static int run(Map<String, String> env) throws Exception {
        String host = env.getOrDefault("FERFORGE_HOST", "localhost");
        long every = Long.parseLong(env.getOrDefault("FERFORGE_EVERY_MS", "500"));
        long duration = Long.parseLong(env.getOrDefault("FERFORGE_DURATION_S", "120")) * 1000;
        Path out = Path.of(env.getOrDefault("FERFORGE_OUT", "reset-probe.txt"));
        List<String> lines = new ArrayList<>();
        lines.add("Fer forge reset probe, " + Instant.now().truncatedTo(ChronoUnit.SECONDS) + ", one call every " + every
                + " ms for " + duration / 1000 + " s");
        lines.add("start ms  duration ms  outcome");
        List<Call> calls = new ArrayList<>();
        long begin = System.nanoTime();
        ScoreService service = null;
        while ((System.nanoTime() - begin) / 1_000_000 < duration) {
            long start = (System.nanoTime() - begin) / 1_000_000;
            String outcome;
            try {
                if (service == null) {
                    service = JudgeClient.lookUp(host, 1099);
                }
                service.currentRound(tn.fss.ferforge.common.space.SpaceIds.MAIN);
                outcome = "ok";
            } catch (Exception e) {
                service = null; // look it up again next time
                outcome = rootName(e);
            }
            long took = (System.nanoTime() - begin) / 1_000_000 - start;
            calls.add(new Call(start, took, outcome));
            lines.add(start + "  " + took + "  " + outcome + "  " + Instant.now().truncatedTo(ChronoUnit.MILLIS));
            System.out.println(start + " ms: " + outcome + " in " + took + " ms");
            Thread.sleep(every);
        }
        lines.addAll(summarize(calls));
        Files.write(out, lines, StandardCharsets.UTF_8);
        summarize(calls).forEach(System.out::println);
        return 0;
    }

    static List<String> summarize(List<Call> calls) {
        List<String> out = new ArrayList<>();
        long failed = calls.stream().filter(c -> !c.ok()).count();
        out.add("calls: " + calls.size() + ", failed: " + failed);
        Call longest = calls.stream().max((a, b) -> Long.compare(a.durationMillis(), b.durationMillis())).orElseThrow();
        out.add("longest single call: " + longest.durationMillis() + " ms (" + longest.outcome() + ")");
        Call firstFailure = calls.stream().filter(c -> !c.ok()).findFirst().orElse(null);
        if (firstFailure == null) {
            out.add("no failed call");
            return out;
        }
        Call recovered = calls.stream().filter(c -> c.ok() && c.startMillis() > firstFailure.startMillis()).findFirst().orElse(null);
        if (recovered == null) {
            out.add("first failed call started at +" + firstFailure.startMillis() + " ms; no success after it");
        } else {
            long end = recovered.startMillis() + recovered.durationMillis();
            out.add("first failed call started at +" + firstFailure.startMillis() + " ms; first success after it ended at +"
                    + end + " ms; outage seen by the judge " + (end - firstFailure.startMillis()) + " ms");
        }
        Map<String, Integer> reasons = new TreeMap<>();
        calls.stream().filter(c -> !c.ok()).forEach(c -> reasons.merge(c.outcome(), 1, Integer::sum));
        out.add("failures: " + String.join(", ", reasons.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList()));
        return out;
    }

    private static String rootName(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName();
    }
}
