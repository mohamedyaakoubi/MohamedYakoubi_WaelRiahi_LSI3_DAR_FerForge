package tn.fss.ferforge.load;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Turns the lines of every load process into the numbers N1 and N2 ask for: send to receipt,
 * receipt to ranking (JMS, as a room screen gets it, and WebSocket, as a browser gets it), first
 * heartbeat to "present", errors, and each container's CPU and memory.
 *
 * <p>A ranking's number is the record position of the evaluation plus one (RankingEvent), so each
 * receipt is joined to its ranking by number. JMS rankings are joined within the same process (each
 * process has its own subscriber); WebSocket rankings from any viewer process are joined to the
 * receipt from any judges process, which works because the containers share one clock.
 *
 * <p>Usage: {@code report FOLDER}: every {@code *.csv} in the folder is a load log, and
 * {@code stats.txt}, if present, holds Docker's samples ({@code epoch,name,cpu%,mem / limit}).
 */
final class LoadReport {

    private LoadReport() {}

    static void main(Path folder) throws IOException {
        List<EventLog.Line> lines = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".csv")).sorted().toList()) {
                lines.addAll(EventLog.read(file));
            }
        }
        Path stats = folder.resolve("stats.txt");
        List<String> samples = Files.exists(stats) ? Files.readAllLines(stats, StandardCharsets.UTF_8) : List.of();
        List<String> report = summarize(lines, samples);
        Files.write(folder.resolve("summary.txt"), report, StandardCharsets.UTF_8);
        report.forEach(System.out::println);
    }

    static List<String> summarize(List<EventLog.Line> lines, List<String> statsLines) {
        List<String> out = new ArrayList<>();
        Map<Long, Long> receiptMicrosByPosition = new HashMap<>();
        Map<String, Long> jmsArrival = new HashMap<>(); // source + "#" + seq -> micros
        Map<String, Long> firstBeat = new HashMap<>();   // source + "#" + judge
        Map<String, Long> firstPresent = new HashMap<>();
        Map<String, Long> dropped = new TreeMap<>();
        List<Double> toReceipt = new ArrayList<>();
        List<Double> callOnly = new ArrayList<>();
        List<EventLog.Line> receipts = new ArrayList<>();
        int sent = 0;
        Map<String, Integer> refusals = new TreeMap<>();
        Map<String, Integer> errors = new TreeMap<>();
        Set<String> opened = new HashSet<>();
        Map<String, String> closed = new TreeMap<>();
        List<EventLog.Line> wsEvents = new ArrayList<>();
        Map<String, Integer> httpByStatus = new TreeMap<>();
        List<Double> httpOk = new ArrayList<>();

        for (EventLog.Line l : lines) {
            switch (l.kind()) {
                case EventLog.SEND -> sent++;
                case EventLog.RECEIPT -> {
                    receipts.add(l);
                    toReceipt.add(Double.parseDouble(l.value()));
                    receiptMicrosByPosition.put(Long.parseLong(l.key()), l.micros());
                }
                case EventLog.CALL -> callOnly.add(Double.parseDouble(l.value()));
                case EventLog.REFUSED -> refusals.merge(l.value(), 1, Integer::sum);
                case EventLog.ERROR -> errors.merge(l.key() + " " + l.value(), 1, Integer::sum);
                case EventLog.RANKING -> jmsArrival.merge(l.source() + "#" + l.key(), l.micros(), Math::min);
                case EventLog.BEAT -> firstBeat.merge(l.source() + "#" + l.who(), l.micros(), Math::min);
                case EventLog.PRESENCE -> firstPresent.merge(l.source() + "#" + l.who(), l.micros(), Math::min);
                case EventLog.DROPPED -> dropped.merge(l.key(), Long.parseLong(l.value()), Math::max);
                case EventLog.WS_OPEN -> opened.add(l.who());
                case EventLog.WS_EVENT -> wsEvents.add(l);
                case EventLog.WS_CLOSED -> closed.put(l.who(), l.key());
                case EventLog.HTTP -> {
                    String[] statusAndMillis = l.value().split(":", 2);
                    httpByStatus.merge(statusAndMillis[0], 1, Integer::sum);
                    if (statusAndMillis[0].equals("200") && statusAndMillis.length == 2) {
                        httpOk.add(Double.parseDouble(statusAndMillis[1]));
                    }
                }
                default -> { }
            }
        }

        int refused = refusals.values().stream().mapToInt(Integer::intValue).sum();
        int errorCount = errors.values().stream().mapToInt(Integer::intValue).sum();
        out.add(String.format(Locale.ROOT, "evaluations: %d sent, %d accepted, %d refused%s, %d errors%s", sent,
                receipts.size(), refused, counts(refusals), errorCount, counts(errors)));
        out.add("send to receipt ms: " + Stats.of(toReceipt).summary());
        out.add("submit call alone (RMI) ms: " + Stats.of(callOnly).summary());

        List<Double> receiptToJms = new ArrayList<>();
        List<Double> sendToJms = new ArrayList<>();
        int missing = 0;
        for (EventLog.Line r : receipts) {
            Long arrival = jmsArrival.get(r.source() + "#" + (Long.parseLong(r.key()) + 1));
            if (arrival == null) {
                missing++;
                continue;
            }
            double afterReceipt = (arrival - r.micros()) / 1000.0;
            receiptToJms.add(afterReceipt);
            sendToJms.add(afterReceipt + Double.parseDouble(r.value()));
        }
        out.add("receipt to ranking (JMS) ms: " + Stats.of(receiptToJms).summary());
        out.add("send to ranking (JMS) ms: " + Stats.of(sendToJms).summary());
        out.add("rankings missing (JMS): " + missing + " of " + receipts.size());

        List<Double> receiptToWs = new ArrayList<>();
        for (EventLog.Line w : wsEvents) {
            Long receipt = receiptMicrosByPosition.get(Long.parseLong(w.key()) - 1);
            if (receipt != null) {
                receiptToWs.add((w.micros() - receipt) / 1000.0);
            }
        }
        out.add("receipt to ranking (WebSocket) ms: " + Stats.of(receiptToWs).summary());
        if (!opened.isEmpty()) {
            out.add(String.format(Locale.ROOT, "WebSocket rankings received: %d of %d expected (%d viewers x %d accepted evaluations)",
                    receiptToWs.size(), opened.size() * receipts.size(), opened.size(), receipts.size()));
            out.add("WebSocket connections: " + opened.size() + " opened, " + closed.size() + " closed before the end"
                    + (closed.isEmpty() ? "" : " (codes: " + String.join(", ", new TreeMap<>(countValues(closed)).keySet()) + ")"));
        }

        List<Double> beatToPresent = new ArrayList<>();
        firstBeat.forEach((judge, beat) -> {
            Long present = firstPresent.get(judge);
            if (present != null) {
                beatToPresent.add((present - beat) / 1000.0);
            }
        });
        out.add("first heartbeat to shown present ms: " + Stats.of(beatToPresent).summary()
                + (firstBeat.size() > beatToPresent.size() ? "; never shown present: " + (firstBeat.size() - beatToPresent.size()) : ""));
        out.add("heartbeats dropped by the server: " + (dropped.isEmpty() ? "none"
                : String.join(", ", dropped.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList())));

        if (!httpByStatus.isEmpty()) {
            int reads = httpByStatus.values().stream().mapToInt(Integer::intValue).sum();
            out.add("HTTP reads: " + reads + " (" + String.join(", ", httpByStatus.entrySet().stream()
                    .map(e -> e.getKey() + ": " + e.getValue()).toList()) + "); 200 answers ms: " + Stats.of(httpOk).summary());
        }
        out.addAll(containerStats(statsLines));
        return out;
    }

    private static String counts(Map<String, Integer> byReason) {
        return byReason.isEmpty() ? "" : " (" + String.join(", ", byReason.entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue()).toList()) + ")";
    }

    private static Map<String, Integer> countValues(Map<String, String> byWho) {
        Map<String, Integer> counts = new TreeMap<>();
        byWho.values().forEach(v -> counts.merge(v, 1, Integer::sum));
        return counts;
    }

    /** Lines of {@code epoch,name,cpu%,used / limit}; samples Docker could not read ("--") are skipped. */
    private static List<String> containerStats(List<String> statsLines) {
        record Acc(List<Double> cpu, double[] peakMem) {}
        Map<String, Acc> byName = new LinkedHashMap<>();
        for (String line : statsLines) {
            String[] f = line.split(",", -1);
            if (f.length != 4 || !f[2].endsWith("%")) {
                continue;
            }
            double mem = mebibytes(f[3].split("/")[0].strip());
            Acc acc = byName.computeIfAbsent(f[1].strip(), n -> new Acc(new ArrayList<>(), new double[] {0}));
            acc.cpu().add(Double.parseDouble(f[2].substring(0, f[2].length() - 1)));
            if (!Double.isNaN(mem)) {
                acc.peakMem()[0] = Math.max(acc.peakMem()[0], mem);
            }
        }
        List<String> out = new ArrayList<>();
        byName.forEach((name, acc) -> out.add(String.format(Locale.ROOT, "%s: CPU mean %.1f%%, peak %.1f%%; memory peak %.1f MiB (%d samples)",
                name, acc.cpu().stream().mapToDouble(Double::doubleValue).average().orElse(0),
                acc.cpu().stream().mapToDouble(Double::doubleValue).max().orElse(0), acc.peakMem()[0], acc.cpu().size())));
        return out;
    }

    /** A size as Docker prints it (B, KiB, MiB, GiB; also kB, MB, GB) in MiB; NaN when unreadable. */
    static double mebibytes(String text) {
        String t = text.strip();
        String[][] units = {{"GiB", "1024"}, {"MiB", "1"}, {"KiB", "0.0009765625"}, {"GB", "953.67431640625"},
                {"MB", "0.95367431640625"}, {"kB", "0.0009536743164"}, {"B", "0.00000095367431640625"}};
        for (String[] unit : units) {
            if (t.endsWith(unit[0])) {
                try {
                    return Double.parseDouble(t.substring(0, t.length() - unit[0].length())) * Double.parseDouble(unit[1]);
                } catch (NumberFormatException e) {
                    return Double.NaN;
                }
            }
        }
        return Double.NaN;
    }
}
