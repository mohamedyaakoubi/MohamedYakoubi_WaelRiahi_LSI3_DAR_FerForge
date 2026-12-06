package tn.fss.ferforge.server.ai;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The AI ledger (F15): one line per model call, numbers only (when, what for, who, which model,
 * tokens, dollars, outcome), never a prompt or an answer. It is read back at start, so the caps
 * hold across restarts.
 */
public final class Ledger implements AutoCloseable {

    /** One call. {@code outcome} is "ok" or the class of the error. */
    public record Entry(Instant at, String purpose, String who, String model, long inputTokens, long outputTokens, double usd,
                        String outcome) {}

    private final FileChannel channel;
    private final List<Entry> entries;

    private Ledger(FileChannel channel, List<Entry> entries) {
        this.channel = channel;
        this.entries = entries;
    }

    public static Ledger open(Path file) throws IOException {
        List<Entry> entries = new ArrayList<>();
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> m = CanonicalJson.read(line);
                entries.add(new Entry(Instant.parse((String) m.get("at")), (String) m.get("purpose"), (String) m.get("who"),
                        (String) m.get("model"), ((Number) m.get("inputTokens")).longValue(), ((Number) m.get("outputTokens")).longValue(),
                        ((Number) m.get("usd")).doubleValue(), (String) m.get("outcome")));
            }
        }
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.APPEND);
        return new Ledger(channel, entries);
    }

    public synchronized void record(Entry e) throws IOException {
        String line = CanonicalJson.write(Map.of("at", e.at().toString(), "purpose", e.purpose(), "who", e.who(), "model", e.model(),
                "inputTokens", e.inputTokens(), "outputTokens", e.outputTokens(), "usd", e.usd(), "outcome", e.outcome()));
        channel.write(ByteBuffer.wrap((line + "\n").getBytes(StandardCharsets.UTF_8)));
        channel.force(true);
        entries.add(e);
    }

    public synchronized double spent() {
        return entries.stream().mapToDouble(Entry::usd).sum();
    }

    public synchronized double spentSince(Instant start) {
        return entries.stream().filter(e -> !e.at().isBefore(start)).mapToDouble(Entry::usd).sum();
    }

    public synchronized double spentBy(String who) {
        return entries.stream().filter(e -> e.who().equals(who)).mapToDouble(Entry::usd).sum();
    }

    public synchronized int calls() {
        return entries.size();
    }

    @Override
    public synchronized void close() throws IOException {
        channel.close();
    }
}
