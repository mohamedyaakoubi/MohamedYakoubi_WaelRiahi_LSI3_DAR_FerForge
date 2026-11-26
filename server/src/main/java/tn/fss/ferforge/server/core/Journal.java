package tn.fss.ferforge.server.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Fingerprints;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * The append-only, hash-chained record (design section 4, F10). One JSON line per record. Each
 * record's fingerprint is the SHA-256 of the canonical JSON of its position, type, payload, server
 * time and the previous fingerprint. A record is flushed to disk before {@link #append} returns, and
 * the whole chain is checked when the file is opened (threat model T4).
 */
public final class Journal implements AutoCloseable {

    public static final String GENESIS = "0".repeat(64);

    public record Entry(long position, String type, Map<String, Object> payload, long serverMillis,
                        String prevHash, String hash) {}

    private final FileChannel channel;
    private final List<Entry> entries;
    /**
     * Set when a write fails. The file may then hold part of a record that memory does not, so every
     * later write is refused instead of extending a chain that would no longer verify.
     */
    private boolean broken;

    private Journal(FileChannel channel, List<Entry> entries) {
        this.channel = channel;
        this.entries = entries;
    }

    public static Journal open(Path file) throws IOException {
        List<Entry> entries = new ArrayList<>();
        if (Files.exists(file)) {
            String prev = GENESIS;
            long position = 0;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                Entry entry = parse(line);
                if (entry.position() != position || !entry.prevHash().equals(prev)) {
                    throw new IllegalStateException("record " + position + " does not follow record " + (position - 1));
                }
                if (!hashOf(entry.position(), entry.type(), entry.payload(), entry.serverMillis(), entry.prevHash())
                        .equals(entry.hash())) {
                    throw new IllegalStateException("record " + position + " does not match its fingerprint");
                }
                entries.add(entry);
                prev = entry.hash();
                position++;
            }
        }
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
        return new Journal(channel, entries);
    }

    public synchronized Entry append(String type, Map<String, Object> payload, long serverMillis) {
        if (broken) {
            throw new IllegalStateException("an earlier write to the record failed; restart the server");
        }
        long position = entries.size();
        String prev = entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
        String hash = hashOf(position, type, payload, serverMillis, prev);
        Entry entry = new Entry(position, type, Map.copyOf(payload), serverMillis, prev, hash);
        Map<String, Object> line = new LinkedHashMap<>(body(position, type, payload, serverMillis, prev));
        line.put("hash", hash);
        try {
            channel.write(ByteBuffer.wrap((CanonicalJson.write(line) + "\n").getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        } catch (IOException e) {
            broken = true;
            throw new IllegalStateException("could not write the record to disk", e);
        }
        entries.add(entry);
        return entry;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized String headHash() {
        return entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries);
    }

    @Override
    public synchronized void close() throws IOException {
        channel.close();
    }

    static String hashOf(long position, String type, Map<String, Object> payload, long serverMillis, String prev) {
        return Fingerprints.sha256Hex(CanonicalJson.bytes(body(position, type, payload, serverMillis, prev)));
    }

    private static Map<String, Object> body(long position, String type, Map<String, Object> payload, long serverMillis,
                                            String prev) {
        return Map.of("position", position, "type", type, "payload", payload, "serverMillis", serverMillis,
                "prev", prev);
    }

    @SuppressWarnings("unchecked")
    private static Entry parse(String line) {
        Map<String, Object> map = CanonicalJson.read(line);
        return new Entry(((Number) map.get("position")).longValue(), (String) map.get("type"),
                (Map<String, Object>) map.get("payload"), ((Number) map.get("serverMillis")).longValue(),
                (String) map.get("prev"), (String) map.get("hash"));
    }
}
